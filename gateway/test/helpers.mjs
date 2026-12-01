import crypto from 'node:crypto';
import fs from 'node:fs';
import http from 'node:http';
import os from 'node:os';
import path from 'node:path';
import { createGatewayServer } from '../src/server.mjs';

export function tmpDir(prefix = 'ink-gw-test-') {
  return fs.realpathSync(fs.mkdtempSync(path.join(os.tmpdir(), prefix)));
}

/** Starts a gateway on an ephemeral loopback port with its own data dir and a random pairing secret. */
export async function startGateway(env = {}, options = {}) {
  const dataDir = tmpDir();
  const secret = crypto.randomBytes(16).toString('hex');
  const gateway = createGatewayServer({ dataDir, env: { INK_GATEWAY_TOKEN: secret, ...env }, ...options });
  await new Promise((resolve) => gateway.server.listen(0, '127.0.0.1', resolve));
  const { port } = gateway.server.address();
  const headers = new Headers({ 'Content-Type': 'application/json' });
  headers.set('Authorization', `Bearer ${secret}`);
  return {
    ...gateway,
    dataDir,
    port,
    secret,
    headers,
    base: `http://127.0.0.1:${port}`,
    async close() {
      gateway.server.closeAllConnections();
      await new Promise((resolve) => gateway.server.close(resolve));
      fs.rmSync(dataDir, { recursive: true, force: true });
    },
  };
}

/**
 * Local stand-in for an upstream provider. The handler gets (req, res, body, callNumber);
 * every request is recorded as { url, headers, body }.
 */
export async function startFixture(handler) {
  const requests = [];
  const server = http.createServer((req, res) => {
    const chunks = [];
    req.on('data', (chunk) => chunks.push(chunk));
    req.on('end', () => {
      let body = null;
      try {
        body = JSON.parse(Buffer.concat(chunks).toString('utf8'));
      } catch {
        // Left null
      }
      requests.push({ url: req.url, headers: req.headers, body });
      Promise.resolve(handler(req, res, body, requests.length)).catch(() => res.destroy());
    });
  });
  await new Promise((resolve) => server.listen(0, '127.0.0.1', resolve));
  return {
    requests,
    url: `http://127.0.0.1:${server.address().port}`,
    async close() {
      server.closeAllConnections();
      await new Promise((resolve) => server.close(resolve));
    },
  };
}

/** Writes each payload as one SSE data line and ends the response. */
export function sendSseData(res, payloads, { eol = '\n', done = false } = {}) {
  res.writeHead(200, { 'Content-Type': 'text/event-stream' });
  for (const payload of payloads) res.write(`data: ${JSON.stringify(payload)}${eol}${eol}`);
  if (done) res.write(`data: [DONE]${eol}${eol}`);
  res.end();
}

export function parseSse(text) {
  const events = [];
  for (const block of text.split('\n\n')) {
    if (!block.trim()) continue;
    if (block.startsWith(':')) {
      events.push({ event: 'comment', data: block });
      continue;
    }
    const event = block.match(/^event: (.*)$/m)?.[1];
    const data = block.match(/^data: (.*)$/m)?.[1];
    events.push({ event, data: data ? JSON.parse(data) : null });
  }
  return events;
}

/** POSTs /v1/ask and returns the status, the parsed SSE events and the raw body. */
export async function ask(gateway, body, init = {}) {
  const res = await fetch(`${gateway.base}/v1/ask`, { method: 'POST', headers: gateway.headers, body: JSON.stringify(body), ...init });
  const text = await res.text();
  const isSse = (res.headers.get('content-type') || '').startsWith('text/event-stream');
  return { status: res.status, text, events: isSse ? parseSse(text) : [], json: isSse ? null : JSON.parse(text) };
}

export function eventsOf(result, name) {
  return result.events.filter((e) => e.event === name).map((e) => e.data);
}

export function streamedText(result) {
  return eventsOf(result, 'delta').map((d) => d.text).join('');
}
