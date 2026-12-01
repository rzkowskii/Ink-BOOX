import crypto from 'node:crypto';
import http from 'node:http';
import https from 'node:https';
import path from 'node:path';
import { fileURLToPath } from 'node:url';
import { describeTlsCertificate, isUsableToken, loadEnvFile, loadTlsOptions, redactSecrets, verifyBearerToken } from './auth.mjs';
import { generateArtwork, listConfiguredProviders, resolveProvider, runProviderChat } from './providers.mjs';
import { TaskStore } from './taskStore.mjs';
import { getToolDefinitions, normalizeAccessLevel } from './tools.mjs';

const __dirname = path.dirname(fileURLToPath(import.meta.url));

// The tablet's SSE read timeout must stay at least 3x this, or quiet but healthy replies
// (model thinking, a local model loading, a tool running) get cut off.
export const SSE_HEARTBEAT_MS = 10_000;
const TASK_DEADLINE_MS = 5 * 60_000;
const CHECKPOINT_MS = 5_000;
const MAX_BODY_BYTES = 15 * 1024 * 1024;
const MAX_TASK_ID_LENGTH = 128;
const DEFAULT_PORT = 8787;
const SSE_HEADERS = {
  'Content-Type': 'text/event-stream; charset=utf-8',
  'Cache-Control': 'no-cache',
  Connection: 'keep-alive',
};

class HttpError extends Error {
  constructor(status, message) {
    super(message);
    this.status = status;
  }
}

function readJsonBody(req, maxBytes = MAX_BODY_BYTES) {
  return new Promise((resolve, reject) => {
    if (Number(req.headers['content-length']) > maxBytes) {
      reject(new HttpError(413, 'Request body too large'));
      return;
    }
    const chunks = [];
    let total = 0;
    req.on('data', (chunk) => {
      total += chunk.length;
      if (total > maxBytes) {
        // Stop buffering but let the upload drain, so the 413 reaches the client instead of a reset.
        chunks.length = 0;
        reject(new HttpError(413, 'Request body too large'));
        return;
      }
      chunks.push(chunk);
    });
    req.on('end', () => {
      try {
        const raw = Buffer.concat(chunks).toString('utf8');
        resolve(raw ? JSON.parse(raw) : {});
      } catch {
        reject(new HttpError(400, 'Invalid JSON body'));
      }
    });
    req.on('error', reject);
  });
}

function sendJson(res, status, data) {
  const body = JSON.stringify(data);
  res.writeHead(status, {
    'Content-Type': 'application/json; charset=utf-8',
    'Content-Length': Buffer.byteLength(body),
  });
  res.end(body);
}

/** Reads a JSON object body, or answers 400/413 and returns null. */
async function readObjectBody(req, res) {
  let body;
  try {
    body = await readJsonBody(req);
  } catch (err) {
    sendJson(res, err.status || 400, { error: err.message });
    return null;
  }
  if (!body || typeof body !== 'object' || Array.isArray(body)) {
    sendJson(res, 400, { error: 'JSON object body required' });
    return null;
  }
  return body;
}

function sendSse(res, event, data) {
  res.write(`event: ${event}\ndata: ${JSON.stringify(data)}\n\n`);
}

function isOpen(res) {
  return !res.destroyed && !res.writableEnded;
}

function chatMessages(body) {
  const raw = Array.isArray(body.messages) ? body.messages : [{ role: 'user', content: String(body.prompt || '') }];
  return raw
    .filter((m) => m && typeof m === 'object' && typeof m.content === 'string')
    .map((m) => ({ role: m.role === 'assistant' ? 'assistant' : 'user', content: m.content }));
}

function chatImages(body) {
  if (!Array.isArray(body.images)) return [];
  return body.images
    .filter((img) => img && typeof img === 'object' && typeof img.base64 === 'string')
    .map((img) => ({ base64: img.base64, mimeType: /^image\/[a-z0-9.+-]+$/i.test(img.mimeType) ? img.mimeType : 'image/png' }));
}

export function isLoopbackHost(host) {
  return ['127.0.0.1', '::1', 'localhost'].includes(String(host).trim().toLowerCase());
}

/** Where to listen. The gateway is reachable only from this Mac unless INK_GATEWAY_HOST opts in to more. */
export function listenAddress(env = process.env) {
  const port = Number(env.INK_GATEWAY_PORT || DEFAULT_PORT);
  return {
    host: String(env.INK_GATEWAY_HOST || '').trim() || '127.0.0.1',
    port: Number.isInteger(port) && port > 0 && port < 65536 ? port : DEFAULT_PORT,
  };
}

/** Plain-language problems with the configuration, logged once at startup. Never includes a secret. */
export function startupWarnings({ env = process.env, host, port, tlsInfo }) {
  const warnings = [];
  if (!isUsableToken(env.INK_GATEWAY_TOKEN)) {
    warnings.push('INK_GATEWAY_TOKEN missing or still the template placeholder - every request will get 401. Run: openssl rand -hex 32');
  }
  if (env.INK_GATEWAY_PORT && String(port) !== String(env.INK_GATEWAY_PORT).trim()) {
    warnings.push(`Invalid INK_GATEWAY_PORT - using ${port}.`);
  }
  if (!tlsInfo && !isLoopbackHost(host)) {
    warnings.push(
      `WARNING: listening on ${host} without TLS. The pairing secret, page text, photos and replies cross that network unencrypted. `
      + 'Use this only on a network you trust, or set INK_TLS_CERT and INK_TLS_KEY, or set INK_GATEWAY_HOST=127.0.0.1 and reach the gateway through adb reverse.',
    );
  }
  if (tlsInfo?.selfSigned) {
    warnings.push('WARNING: the TLS certificate is self-signed. The Ink app accepts only publicly trusted certificates (for example one from `tailscale cert`), so the tablet will refuse this connection.');
  }
  if (tlsInfo?.expired) {
    warnings.push(`WARNING: the TLS certificate expired on ${tlsInfo.validTo}. Renew it and restart the gateway.`);
  }
  return warnings;
}

export function createGatewayServer(options = {}) {
  const env = options.env || process.env;
  const dataDir = options.dataDir || path.join(__dirname, '..', 'data');
  const heartbeatMs = options.heartbeatMs || SSE_HEARTBEAT_MS;
  const deadlineMs = options.deadlineMs || TASK_DEADLINE_MS;
  const taskStore = new TaskStore(dataDir);
  const accessLevel = normalizeAccessLevel(env.INK_ACCESS_LEVEL);
  const requestedLevel = String(env.INK_ACCESS_LEVEL ?? '').trim().toLowerCase();
  if (requestedLevel && requestedLevel !== accessLevel) {
    console.error(`Invalid INK_ACCESS_LEVEL "${requestedLevel.slice(0, 40)}" - falling back to isolated (use isolated | workspace | mac_full)`);
  }
  const workspaceDir = env.INK_WORKSPACE_DIR || path.resolve(__dirname, '..', '..');
  const token = env.INK_GATEWAY_TOKEN || '';
  const toolConfig = { env, accessLevel, workspaceDir, dataDir };
  // Replies still being generated, by task id: a retry of the same task attaches here instead of
  // starting a second paid provider run.
  const inFlight = new Map();

  const openStream = (res, taskId, run, attached) => {
    res.writeHead(200, SSE_HEADERS);
    sendSse(res, 'started', { taskId, provider: run.provider, accessLevel, ...(attached ? { attached: true } : {}) });
    if (attached && run.text) sendSse(res, 'delta', { type: 'delta', text: run.text });
    run.listeners.add(res);
    res.once('close', () => run.listeners.delete(res));
  };

  const ask = async (req, res) => {
    const body = await readObjectBody(req, res);
    if (!body) return;

    const taskId = String(body.taskId || req.headers['idempotency-key'] || crypto.randomUUID());
    if (taskId.length > MAX_TASK_ID_LENGTH) {
      return sendJson(res, 400, { error: `taskId too long (max ${MAX_TASK_ID_LENGTH} characters)` });
    }
    const existing = taskStore.getTask(taskId);
    if (existing && existing.status === 'completed') {
      // Reconcile retry without duplicating upstream API charges or side effects
      res.writeHead(200, SSE_HEADERS);
      sendSse(res, 'reconciled', { taskId, text: existing.responseText, provider: existing.provider, model: existing.model });
      sendSse(res, 'done', existing);
      return res.end();
    }
    const running = inFlight.get(taskId);
    if (running) return openStream(res, taskId, running, true);

    // A provider the tablet named is used or refused, never swapped: the choice decides where the page is sent.
    const requested = typeof body.provider === 'string' ? body.provider.trim() : '';
    const providers = listConfiguredProviders(env);
    if (requested && !(Object.hasOwn(providers, requested) && providers[requested].configured)) {
      const configured = Object.keys(providers).filter((name) => providers[name].configured);
      return sendJson(res, 409, {
        error: `"${requested.slice(0, 32)}" is not set up on the Mac gateway. Set up: ${configured.join(', ') || 'none'}.`,
        code: 'provider_not_configured',
        configured,
      });
    }
    const provider = resolveProvider(requested || null, env);
    if (!provider) {
      return sendJson(res, 503, {
        error: 'No AI provider configured on the Mac gateway. Add OPENAI_API_KEY, ANTHROPIC_API_KEY, GEMINI_API_KEY, or OLLAMA_BASE_URL.',
      });
    }
    const messages = chatMessages(body);
    const images = chatImages(body);
    if (images.length === 0 && !messages.some((m) => m.content.trim())) {
      return sendJson(res, 400, { error: 'A prompt or a messages array with text is required' });
    }

    const taskRecord = {
      taskId,
      status: 'running',
      provider,
      mode: typeof body.mode === 'string' ? body.mode.slice(0, 40) : 'notebook',
      createdAt: Date.now(),
      updatedAt: Date.now(),
      responseText: '',
      toolLog: [],
    };
    taskStore.saveTask(taskRecord);

    const controller = new AbortController();
    taskStore.registerAbortController(taskId, controller);
    const run = { provider, text: '', listeners: new Set() };
    inFlight.set(taskId, run);
    const emit = (event, data) => {
      for (const listener of run.listeners) {
        if (isOpen(listener)) sendSse(listener, event, data);
      }
    };
    let timedOut = false;
    const deadline = setTimeout(() => {
      timedOut = true;
      controller.abort();
    }, deadlineMs);
    deadline.unref();
    // Comment lines keep the connection visibly alive while nothing is streaming. A listener that has
    // gone away is only skipped: the task keeps running so the tablet can recover the reply later.
    const heartbeat = setInterval(() => {
      for (const listener of run.listeners) {
        if (isOpen(listener)) listener.write(': hb\n\n');
      }
    }, heartbeatMs);
    heartbeat.unref();
    openStream(res, taskId, run, false);
    let lastCheckpoint = Date.now();

    try {
      const result = await runProviderChat({
        provider,
        messages,
        systemPrompt: typeof body.systemPrompt === 'string' ? body.systemPrompt : '',
        images,
        enableTools: body.enableTools !== false,
        config: toolConfig,
        signal: controller.signal,
        onEvent: (ev) => {
          if (ev.type === 'delta') {
            run.text += ev.text;
            if (Date.now() - lastCheckpoint > CHECKPOINT_MS) {
              // Persist the reply so far, so a crash or restart loses seconds rather than the whole answer.
              lastCheckpoint = Date.now();
              taskRecord.responseText = run.text;
              taskRecord.updatedAt = lastCheckpoint;
              try {
                taskStore.saveTask(taskRecord);
              } catch {
                // The final save reports disk problems
              }
            }
          }
          emit(ev.type, ev);
        },
      });

      taskRecord.status = 'completed';
      taskRecord.model = result.model;
      taskRecord.responseText = result.text;
      taskRecord.toolLog = result.toolLog;
      taskRecord.usage = result.usage;
      taskRecord.updatedAt = Date.now();
      taskStore.saveTask(taskRecord);
      try {
        taskStore.recordUsage({
          taskId,
          provider: result.provider,
          model: result.model,
          inputTokens: result.usage?.inputTokens || 0,
          outputTokens: result.usage?.outputTokens || 0,
        });
      } catch (err) {
        console.error('usage log write failed:', err.message);
      }
      emit('done', taskRecord);
    } catch (err) {
      // Only an explicit /cancel is a cancellation; the deadline is a failure the user did not ask for.
      const cancelled = controller.signal.aborted && !timedOut;
      const message = timedOut
        ? 'Mac gateway time limit reached before the reply finished.'
        : redactSecrets(err?.message || String(err), env);
      taskRecord.status = cancelled ? 'cancelled' : 'failed';
      taskRecord.error = message;
      // Keep what was already streamed, so recovery can still return the partial reply.
      taskRecord.responseText = run.text;
      if (run.text) taskRecord.partial = true;
      taskRecord.updatedAt = Date.now();
      try {
        taskStore.saveTask(taskRecord);
      } catch (saveErr) {
        console.error('task save failed:', saveErr.message);
      }
      emit(cancelled ? 'cancelled' : 'error', { taskId, error: message, partial: Boolean(run.text) });
    } finally {
      clearTimeout(deadline);
      clearInterval(heartbeat);
      taskStore.clearAbortController(taskId);
      inFlight.delete(taskId);
      for (const listener of run.listeners) {
        if (isOpen(listener)) listener.end();
      }
    }
  };

  const route = async (req, res) => {
    let url;
    try {
      url = new URL(req.url || '/', 'http://localhost');
    } catch {
      return sendJson(res, 400, { error: 'Malformed request URL' });
    }

    if (req.method === 'GET' && url.pathname === '/health') {
      return sendJson(res, 200, {
        status: 'ok',
        service: 'ink-mac-gateway',
        accessLevel,
        authConfigured: isUsableToken(token),
        providers: listConfiguredProviders(env),
        sseHeartbeatMs: heartbeatMs,
        timestamp: Date.now(),
      });
    }

    if (!verifyBearerToken(req, token)) {
      return sendJson(res, 401, { error: 'Unauthorized: valid Bearer token required.' });
    }

    if (req.method === 'GET' && url.pathname === '/v1/capabilities') {
      return sendJson(res, 200, {
        accessLevel,
        workspaceDir,
        providers: listConfiguredProviders(env),
        defaultProvider: resolveProvider(null, env),
        tools: getToolDefinitions(accessLevel, env).map((tool) => tool.name),
      });
    }

    if (req.method === 'GET' && url.pathname === '/v1/usage') {
      return sendJson(res, 200, taskStore.getUsageSummary());
    }

    if (req.method === 'GET' && url.pathname === '/v1/tasks') {
      return sendJson(res, 200, { tasks: taskStore.listTasks(50) });
    }

    const taskMatch = url.pathname.match(/^\/v1\/tasks\/([^/]+)$/);
    if (req.method === 'GET' && taskMatch) {
      const task = taskStore.getTask(taskMatch[1]);
      if (!task) return sendJson(res, 404, { error: 'Task not found' });
      return sendJson(res, 200, task);
    }

    const cancelMatch = url.pathname.match(/^\/v1\/tasks\/([^/]+)\/cancel$/);
    if (req.method === 'POST' && cancelMatch) {
      const updated = taskStore.cancelTask(cancelMatch[1]);
      if (!updated) return sendJson(res, 404, { error: 'Task not found' });
      return sendJson(res, 200, updated);
    }

    if (req.method === 'POST' && url.pathname === '/v1/ask') {
      return ask(req, res);
    }

    if (req.method === 'POST' && url.pathname === '/v1/sketch/generate') {
      const body = await readObjectBody(req, res);
      if (!body) return;
      try {
        const art = await generateArtwork({
          prompt: String(body.prompt || ''),
          config: toolConfig,
        });
        return sendJson(res, 200, art);
      } catch (err) {
        return sendJson(res, 502, { error: redactSecrets(err.message, env) });
      }
    }

    return sendJson(res, 404, { error: 'Not found' });
  };

  // No request may take the process down: every in-flight reply would die with it.
  const handler = (req, res) => {
    route(req, res).catch((err) => {
      console.error('request failed:', req.method, redactSecrets(err?.message || String(err), env));
      if (!isOpen(res)) return;
      if (!res.headersSent) sendJson(res, 500, { error: 'Internal gateway error' });
      else res.end();
    });
  };

  const tls = loadTlsOptions(env);
  const server = tls ? https.createServer(tls, handler) : http.createServer(handler);
  return { server, taskStore, isTls: Boolean(tls), tlsInfo: tls ? describeTlsCertificate(tls.cert) : null };
}

if (process.argv[1] === fileURLToPath(import.meta.url)) {
  // Keys in the gateway's startup environment can be read by other local processes of this user,
  // sandboxed Python included. Keys belong in gateway.conf; with inherited keys, Python is switched off.
  const inheritedSecrets = Object.keys(process.env).filter((k) => /(_API_KEY|_TOKEN)$/.test(k) && process.env[k]);
  if (inheritedSecrets.length > 0) {
    console.warn(`Secrets found in the startup environment (${inheritedSecrets.join(', ')}). Move them to gateway.conf; run_python is off until then.`);
    process.env.INK_ENABLE_PYTHON = '0';
  }
  loadEnvFile(path.join(__dirname, '..', 'gateway.conf'));
  // Backward-compatible fallback if an existing deployment still uses gateway.env
  loadEnvFile(path.join(__dirname, '..', 'gateway.env'));
  // Backstop: a stray rejection is logged instead of ending every in-flight reply.
  process.on('unhandledRejection', (err) => console.error('unhandledRejection:', redactSecrets(err?.stack || String(err))));

  let gateway;
  try {
    gateway = createGatewayServer();
  } catch (err) {
    // Only a TLS setup that cannot be honoured stops the start; serving plain HTTP instead would hide it.
    console.error(`Ink gateway cannot start: ${err.message}`);
    process.exit(1);
  }
  const { server, taskStore, isTls, tlsInfo } = gateway;
  const { host, port } = listenAddress();
  for (const warning of startupWarnings({ host, port, tlsInfo })) console.error(warning);

  let retrying = false;
  server.on('error', (err) => {
    // A LAN or Tailscale address may not exist yet when launchd starts the job at login.
    if (err.code !== 'EADDRNOTAVAIL') throw err;
    if (!retrying) console.error(`Address ${host} is not available yet - retrying every 10 s.`);
    retrying = true;
    setTimeout(() => server.listen(port, host), 10_000);
  });
  server.once('listening', () => {
    console.log(`Ink gateway listening on ${isTls ? 'https' : 'http'}://${host}:${port}`);
    if (tlsInfo) console.log(`TLS certificate for ${tlsInfo.names}, valid to ${tlsInfo.validTo}, SHA-256 ${tlsInfo.fingerprint256}`);
    // Swept only now that this process owns the port: a second copy that failed to bind must not touch live tasks.
    const orphaned = taskStore.failOrphanedRunning();
    if (orphaned) console.log(`Marked ${orphaned} interrupted task(s) as failed.`);
    const retentionMs = Number(process.env.INK_TASK_RETENTION_DAYS) * 24 * 60 * 60 * 1000;
    if (retentionMs > 0) {
      taskStore.prune(retentionMs);
      setInterval(() => taskStore.prune(retentionMs), 6 * 60 * 60 * 1000).unref();
    }
  });
  server.listen(port, host);
}
