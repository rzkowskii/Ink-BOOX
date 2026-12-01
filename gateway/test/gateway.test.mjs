import assert from 'node:assert/strict';
import crypto from 'node:crypto';
import fs from 'node:fs';
import os from 'node:os';
import http from 'node:http';
import { setTimeout as delay } from 'node:timers/promises';
import path from 'node:path';
import test from 'node:test';
import { createGatewayServer } from '../src/server.mjs';
import { executeTool } from '../src/tools.mjs';

test('gateway enforces bearer authentication and reconciles completed tasks', async () => {
  const tmpDir = fs.mkdtempSync(path.join(os.tmpdir(), 'ink-gw-test-'));
  const sessionSecret = crypto.randomBytes(16).toString('hex');
  const { server, taskStore } = createGatewayServer({
    dataDir: tmpDir,
    env: { INK_GATEWAY_TOKEN: sessionSecret, INK_ACCESS_LEVEL: 'isolated' },
  });

  await new Promise((resolve) => server.listen(0, 'localhost', resolve));
  const { port } = server.address();
  const base = `http://localhost:${port}`;
  const authHeaders = new Headers({ 'Content-Type': 'application/json' });
  authHeaders.set('Authorization', `Bearer ${sessionSecret}`);

  try {
    const healthRes = await fetch(`${base}/health`);
    assert.equal(healthRes.status, 200);
    const health = await healthRes.json();
    assert.equal(health.status, 'ok');
    assert.equal(health.authConfigured, true);

    const unauth = await fetch(`${base}/v1/capabilities`);
    assert.equal(unauth.status, 401);

    const authRes = await fetch(`${base}/v1/capabilities`, { headers: authHeaders });
    assert.equal(authRes.status, 200);

    taskStore.saveTask({
      taskId: 'idem-task-1',
      status: 'completed',
      provider: 'openai',
      model: 'gpt-4.1',
      responseText: 'Saved result',
      updatedAt: Date.now(),
    });
    const retryRes = await fetch(`${base}/v1/ask`, {
      method: 'POST',
      headers: authHeaders,
      body: JSON.stringify({ taskId: 'idem-task-1', prompt: 'Repeat?' }),
    });
    assert.equal(retryRes.status, 200);
    const sseBody = await retryRes.text();
    assert.match(sseBody, /event: reconciled/);
    assert.match(sseBody, /Saved result/);
  } finally {
    server.close();
    fs.rmSync(tmpDir, { recursive: true, force: true });
  }
});

test('gateway retains a completed reply after the client disconnects', { timeout: 8_000 }, async () => {
  const dataDir = fs.mkdtempSync(path.join(os.tmpdir(), 'ink-gw-disconnect-'));
  const secret = crypto.randomBytes(16).toString('hex');
  let release;
  const finishProvider = new Promise(resolve => { release = resolve; });
  const provider = http.createServer(async (req, res) => {
    req.resume();
    res.writeHead(200, { 'Content-Type': 'application/x-ndjson' });
    res.write(JSON.stringify({ message: { content: 'First ' } }) + '\n');
    await finishProvider;
    res.end(JSON.stringify({ message: { content: 'second' }, done: true }) + '\n');
  });
  await new Promise(resolve => provider.listen(0, '127.0.0.1', resolve));
  const { server } = createGatewayServer({
    dataDir,
    env: { INK_GATEWAY_TOKEN: secret, OLLAMA_BASE_URL: `http://127.0.0.1:${provider.address().port}` },
  });
  await new Promise(resolve => server.listen(0, '127.0.0.1', resolve));
  const base = `http://127.0.0.1:${server.address().port}`;
  const headers = { 'Authorization': `Bearer ${secret}`, 'Content-Type': 'application/json' };
  const taskId = 'disconnect-fixture';
  const stream = new AbortController();
  try {
    const response = await fetch(`${base}/v1/ask`, {
      method: 'POST', headers, signal: stream.signal,
      body: JSON.stringify({ taskId, provider: 'ollama', prompt: 'Fixture' }),
    });
    assert.equal(response.status, 200);
    await response.body.getReader().read();
    stream.abort();
    release();

    let task;
    for (let i = 0; i < 40; i++) {
      const saved = await fetch(`${base}/v1/tasks/${taskId}`, { headers, signal: AbortSignal.timeout(1000) });
      task = await saved.json();
      if (task.status !== 'running') break;
      await delay(50);
    }
    assert.equal(task.status, 'completed');
    assert.equal(task.responseText, 'First second');
  } finally {
    stream.abort();
    release();
    server.closeAllConnections();
    provider.closeAllConnections();
    await Promise.all([new Promise(resolve => server.close(resolve)), new Promise(resolve => provider.close(resolve))]);
    fs.rmSync(dataDir, { recursive: true, force: true });
  }
});

test('isolated python tool runs code and enforces workspace isolation', async () => {
  const result = await executeTool(
    'run_python',
    { code: 'print(sum(range(1, 11)))' },
    { accessLevel: 'isolated', workspaceDir: '/tmp' },
  );
  assert.equal(result.exitCode, 0);
  assert.equal(result.stdout.trim(), '55');

  await assert.rejects(
    () => executeTool('analyze_text_file', { relative_path: 'package.json' }, { accessLevel: 'isolated', workspaceDir: '/tmp' }),
    /disabled in isolated/,
  );
});
