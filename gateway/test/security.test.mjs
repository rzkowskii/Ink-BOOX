import assert from 'node:assert/strict';
import { execFileSync } from 'node:child_process';
import fs from 'node:fs';
import http from 'node:http';
import https from 'node:https';
import net from 'node:net';
import path from 'node:path';
import test from 'node:test';
import { isUsableToken, loadEnvFile, loadTlsOptions, redactSecrets, verifyBearerToken } from '../src/auth.mjs';
import { createGatewayServer, isLoopbackHost, listenAddress, startupWarnings } from '../src/server.mjs';
import { executeTool, getToolDefinitions, normalizeAccessLevel } from '../src/tools.mjs';
import { ask, startFixture, startGateway, tmpDir } from './helpers.mjs';

const PLACEHOLDER = 'replace-with-random-hex-secret';

function bearer(value) {
  return { headers: { authorization: `Bearer ${value}` } };
}

/** Sends raw bytes, so a request line that fetch would normalise reaches the server untouched. */
function rawRequest(port, text) {
  return new Promise((resolve, reject) => {
    const socket = net.connect(port, '127.0.0.1', () => socket.write(text));
    let reply = '';
    socket.setEncoding('utf8');
    socket.on('data', (chunk) => { reply += chunk; });
    socket.on('end', () => resolve(reply));
    socket.on('error', reject);
  });
}

test('bearer check accepts only the exact secret', () => {
  const secret = 'a'.repeat(15) + 'Z0123456789abcdef';
  assert.equal(verifyBearerToken(bearer(secret), secret), true);
  assert.equal(verifyBearerToken(bearer(`${secret}x`), secret), false);
  assert.equal(verifyBearerToken(bearer(secret.slice(0, -1)), secret), false);
  assert.equal(verifyBearerToken(bearer(secret.toUpperCase()), secret), false);
  assert.equal(verifyBearerToken({ headers: { authorization: secret } }, secret), false);
  assert.equal(verifyBearerToken({ headers: { authorization: `Basic ${secret}` } }, secret), false);
  assert.equal(verifyBearerToken({ headers: {} }, secret), false);
});

test('missing, short and placeholder secrets are never usable', () => {
  assert.equal(isUsableToken(undefined), false);
  assert.equal(isUsableToken(''), false);
  assert.equal(isUsableToken('short-secret'), false);
  assert.equal(isUsableToken(PLACEHOLDER), false);
  assert.equal(isUsableToken('Replace-With-Your-Own-Secret-Here'), false);
  assert.equal(isUsableToken('0123456789abcdef'), true);
  // A request that presents the unusable secret itself must still be refused.
  assert.equal(verifyBearerToken(bearer(PLACEHOLDER), PLACEHOLDER), false);
  assert.equal(verifyBearerToken(bearer('short-secret'), 'short-secret'), false);
  assert.equal(verifyBearerToken(bearer(''), ''), false);
});

test('a gateway left on the template placeholder reports auth as unconfigured and refuses it', async () => {
  const gateway = await startGateway({ INK_GATEWAY_TOKEN: PLACEHOLDER });
  try {
    const health = await (await fetch(`${gateway.base}/health`)).json();
    assert.equal(health.authConfigured, false);
    const res = await fetch(`${gateway.base}/v1/capabilities`, { headers: { Authorization: `Bearer ${PLACEHOLDER}` } });
    assert.equal(res.status, 401);
  } finally {
    await gateway.close();
  }
});

test('every route except /health needs the pairing secret', async () => {
  const gateway = await startGateway({ OLLAMA_BASE_URL: 'http://127.0.0.1:9' });
  try {
    const routes = [
      ['GET', '/v1/capabilities'],
      ['GET', '/v1/usage'],
      ['GET', '/v1/tasks'],
      ['GET', '/v1/tasks/some-task'],
      ['POST', '/v1/tasks/some-task/cancel'],
      ['POST', '/v1/ask'],
      ['POST', '/v1/sketch/generate'],
      ['GET', '/anything-else'],
    ];
    for (const [method, route] of routes) {
      const none = await fetch(`${gateway.base}${route}`, { method });
      assert.equal(none.status, 401, `${method} ${route} without a secret`);
      const wrong = await fetch(`${gateway.base}${route}`, { method, headers: { Authorization: `Bearer ${'0'.repeat(32)}` } });
      assert.equal(wrong.status, 401, `${method} ${route} with a wrong secret`);
    }
    assert.equal((await fetch(`${gateway.base}/health`)).status, 200);
    assert.equal((await fetch(`${gateway.base}/v1/capabilities`, { headers: gateway.headers })).status, 200);
  } finally {
    await gateway.close();
  }
});

test('no response carries a CORS header', async () => {
  const gateway = await startGateway();
  try {
    const res = await fetch(`${gateway.base}/health`, { headers: { Origin: 'http://evil.example' } });
    assert.equal(res.headers.get('access-control-allow-origin'), null);
  } finally {
    await gateway.close();
  }
});

test('a malformed request line gets 400 and the gateway keeps serving', async () => {
  const gateway = await startGateway();
  try {
    for (const target of ['//', '//:x']) {
      const reply = await rawRequest(gateway.port, `GET ${target} HTTP/1.1\r\nHost: localhost\r\nConnection: close\r\n\r\n`);
      assert.match(reply, /^HTTP\/1\.1 400 /, `GET ${target}`);
      assert.match(reply, /Malformed request URL/);
    }
    assert.equal((await fetch(`${gateway.base}/health`)).status, 200);
  } finally {
    await gateway.close();
  }
});

test('malformed ask bodies get 400 and never create a task', async () => {
  const gateway = await startGateway({ OLLAMA_BASE_URL: 'http://127.0.0.1:9' });
  try {
    const post = (body) => fetch(`${gateway.base}/v1/ask`, { method: 'POST', headers: gateway.headers, body });
    for (const body of ['null', '[]', '"text"', '42', '{not json']) {
      assert.equal((await post(body)).status, 400, `body ${body}`);
    }
    const longId = await post(JSON.stringify({ taskId: 'x'.repeat(300), prompt: 'hi' }));
    assert.equal(longId.status, 400);
    assert.match((await longId.json()).error, /taskId too long/);
    const noPrompt = await post(JSON.stringify({ taskId: 'no-prompt', messages: [null, { role: 'user' }, 'text'] }));
    assert.equal(noPrompt.status, 400);
    assert.equal((await fetch(`${gateway.base}/v1/sketch/generate`, { method: 'POST', headers: gateway.headers, body: 'null' })).status, 400);
    assert.deepEqual(gateway.taskStore.listTasks(), []);
    assert.equal((await fetch(`${gateway.base}/health`)).status, 200);
  } finally {
    await gateway.close();
  }
});

test('request bodies over 15 MB are refused with 413', async () => {
  const gateway = await startGateway({ OLLAMA_BASE_URL: 'http://127.0.0.1:9' });
  try {
    const declared = await fetch(`${gateway.base}/v1/ask`, {
      method: 'POST',
      headers: gateway.headers,
      body: JSON.stringify({ taskId: 'too-big', prompt: 'x'.repeat(16 * 1024 * 1024) }),
    });
    assert.equal(declared.status, 413);

    // The same limit holds when no Content-Length announces the size.
    const chunked = await new Promise((resolve, reject) => {
      const req = http.request(`${gateway.base}/v1/ask`, { method: 'POST', headers: Object.fromEntries(gateway.headers) }, (res) => {
        res.resume();
        res.on('end', () => resolve(res.statusCode));
      });
      req.on('error', reject);
      const megabyte = Buffer.alloc(1024 * 1024, 0x20);
      for (let i = 0; i < 16; i++) req.write(megabyte);
      req.end();
    });
    assert.equal(chunked, 413);
    assert.equal(gateway.taskStore.getTask('too-big'), null);
  } finally {
    await gateway.close();
  }
});

test('task ids cannot address files outside the task directory', async () => {
  const gateway = await startGateway();
  try {
    const outside = path.join(gateway.dataDir, 'outside.json');
    fs.writeFileSync(outside, JSON.stringify({ taskId: 'outside', status: 'completed', responseText: 'secret' }));
    for (const id of ['..%2Foutside', '..%2F..%2Foutside', '%2E%2E%2Foutside', '..']) {
      const res = await fetch(`${gateway.base}/v1/tasks/${id}`, { headers: gateway.headers });
      assert.equal(res.status, 404, id);
    }
    assert.equal(gateway.taskStore.getTask('../outside'), null);
    gateway.taskStore.saveTask({ taskId: '../../escape', status: 'completed' });
    assert.deepEqual(fs.readdirSync(gateway.dataDir).sort(), ['outside.json', 'tasks']);
  } finally {
    await gateway.close();
  }
});

test('a provider the tablet names is refused when not set up, never replaced', async () => {
  const upstream = await startFixture((req, res) => res.end());
  const gateway = await startGateway({ OLLAMA_BASE_URL: upstream.url, INK_DEFAULT_PROVIDER: 'ollama' });
  try {
    for (const provider of ['anthropic', 'local', 'constructor', '__proto__', 'nonsense']) {
      const result = await ask(gateway, { taskId: `strict-${provider}`, provider, prompt: 'private page' });
      assert.equal(result.status, 409, provider);
      assert.equal(result.json.code, 'provider_not_configured');
      assert.deepEqual(result.json.configured, ['ollama']);
      assert.match(result.json.error, /ollama/);
      assert.equal(gateway.taskStore.getTask(`strict-${provider}`), null);
    }
    assert.equal(upstream.requests.length, 0, 'nothing may be forwarded to another provider');
  } finally {
    await gateway.close();
    await upstream.close();
  }
});

test('access level values fail closed to isolated', () => {
  assert.equal(normalizeAccessLevel('workspace'), 'workspace');
  assert.equal(normalizeAccessLevel(' Workspace '), 'workspace');
  assert.equal(normalizeAccessLevel('MAC_FULL'), 'mac_full');
  for (const value of [undefined, null, '', 'none', 'off', 'full', '"workspace"', 'workspace # repo only', 'mac_full # x', 'isolated;workspace']) {
    assert.equal(normalizeAccessLevel(value), 'isolated', String(value));
  }
});

test('a mistyped INK_ACCESS_LEVEL is reported as isolated by the server', async (t) => {
  t.mock.method(console, 'error', () => {});
  const gateway = await startGateway({ INK_ACCESS_LEVEL: 'workspace # repo only' });
  try {
    const health = await (await fetch(`${gateway.base}/health`)).json();
    assert.equal(health.accessLevel, 'isolated');
    const capabilities = await (await fetch(`${gateway.base}/v1/capabilities`, { headers: gateway.headers })).json();
    assert.equal(capabilities.accessLevel, 'isolated');
    assert.equal(capabilities.tools.includes('analyze_text_file'), false);
    assert.match(console.error.mock.calls[0].arguments[0], /Invalid INK_ACCESS_LEVEL/);
  } finally {
    await gateway.close();
  }
});

test('file tools exist only outside the isolated tier', () => {
  const names = (level) => getToolDefinitions(level, { INK_ENABLE_PYTHON: '0' }).map((tool) => tool.name);
  assert.deepEqual(names('isolated'), ['web_search']);
  assert.deepEqual(names('none'), ['web_search']);
  assert.deepEqual(names(undefined), ['web_search']);
  assert.deepEqual(names('workspace'), ['web_search', 'analyze_text_file', 'list_workspace_files']);
  assert.deepEqual(names('mac_full'), ['web_search', 'analyze_text_file', 'list_workspace_files']);
});

test('isolated and unrecognised tiers refuse file tools even when called directly', async () => {
  const workspaceDir = tmpDir('ink-ws-');
  fs.writeFileSync(path.join(workspaceDir, 'notes.txt'), 'hello');
  try {
    for (const accessLevel of ['isolated', 'none', 'off', undefined, 'workspace # x']) {
      await assert.rejects(
        () => executeTool('analyze_text_file', { relative_path: 'notes.txt' }, { accessLevel, workspaceDir }),
        /disabled in isolated/,
        String(accessLevel),
      );
      await assert.rejects(
        () => executeTool('list_workspace_files', {}, { accessLevel, workspaceDir }),
        /disabled in isolated/,
        String(accessLevel),
      );
    }
  } finally {
    fs.rmSync(workspaceDir, { recursive: true, force: true });
  }
});

test('workspace tier stays inside the workspace, through traversal and symlinks', async () => {
  const root = tmpDir('ink-ws-');
  const workspaceDir = path.join(root, 'workspace');
  const outside = path.join(root, 'outside');
  fs.mkdirSync(workspaceDir);
  fs.mkdirSync(outside);
  fs.writeFileSync(path.join(workspaceDir, 'notes.txt'), 'inside');
  fs.writeFileSync(path.join(outside, 'private.txt'), 'outside');
  fs.symlinkSync(path.join(outside, 'private.txt'), path.join(workspaceDir, 'link.txt'));
  fs.symlinkSync(outside, path.join(workspaceDir, 'linkdir'));
  // A sibling whose name merely starts with the workspace name is still outside.
  fs.mkdirSync(`${workspaceDir}-other`);
  fs.writeFileSync(path.join(`${workspaceDir}-other`, 'x.txt'), 'outside');
  const read = (relative_path, accessLevel = 'workspace') => executeTool('analyze_text_file', { relative_path }, { accessLevel, workspaceDir });
  try {
    assert.equal((await read('notes.txt')).content, 'inside');
    assert.equal((await read('notes.txt', 'Workspace')).content, 'inside');
    for (const escape of ['../outside/private.txt', '../x', '../workspace-other/x.txt', path.join(outside, 'private.txt'), '/etc/passwd', 'link.txt', 'linkdir/private.txt']) {
      await assert.rejects(() => read(escape), /escapes permitted workspace/, escape);
      await assert.rejects(() => read(escape, 'Workspace'), /escapes permitted workspace/, escape);
    }
    await assert.rejects(
      () => executeTool('list_workspace_files', { subdir: '..' }, { accessLevel: 'workspace', workspaceDir }),
      /escapes permitted workspace/,
    );
    await assert.rejects(
      () => executeTool('list_workspace_files', { subdir: 'linkdir' }, { accessLevel: 'workspace', workspaceDir }),
      /escapes permitted workspace/,
    );
    // Only an explicit mac_full may leave the workspace.
    assert.equal((await read(path.join(outside, 'private.txt'), 'mac_full')).content, 'outside');
    assert.equal((await read('link.txt', 'mac_full')).content, 'outside');
  } finally {
    fs.rmSync(root, { recursive: true, force: true });
  }
});

test('credential files and gateway data are unreadable at every tier', async () => {
  const workspaceDir = tmpDir('ink-ws-');
  const dataDir = path.join(workspaceDir, 'gateway', 'data');
  fs.mkdirSync(path.join(dataDir, 'tasks'), { recursive: true });
  fs.mkdirSync(path.join(workspaceDir, '.git'));
  fs.mkdirSync(path.join(workspaceDir, 'android'));
  const secrets = ['gateway/gateway.conf', 'prod.env', '.env', '.env.local', 'android/keystore.properties', 'android/local.properties', 'ink-release.jks', 'debug.keystore', 'server.pem', '.git/config', 'gateway/data/tasks/reply.json', '.aws/credentials', '.docker/config.json', '.config/gh/hosts.yml', '.netrc', '.npmrc', 'Library/Keychains/login.keychain-db'];
  for (const file of secrets) {
    fs.mkdirSync(path.dirname(path.join(workspaceDir, file)), { recursive: true });
    fs.writeFileSync(path.join(workspaceDir, file), 'SECRET');
  }
  fs.writeFileSync(path.join(workspaceDir, 'notes.txt'), 'fine');
  fs.symlinkSync(path.join(workspaceDir, 'gateway', 'gateway.conf'), path.join(workspaceDir, 'innocent.txt'));
  try {
    for (const accessLevel of ['workspace', 'mac_full']) {
      const config = { accessLevel, workspaceDir, dataDir };
      for (const file of [...secrets, 'innocent.txt']) {
        await assert.rejects(() => executeTool('analyze_text_file', { relative_path: file }, config), /never readable by tools/, `${accessLevel} ${file}`);
      }
      const listing = await executeTool('list_workspace_files', {}, config);
      assert.deepEqual(listing.entries.map((e) => e.name).sort(), ['.config', 'Library', 'android', 'gateway', 'innocent.txt', 'notes.txt']);
      await assert.rejects(() => executeTool('list_workspace_files', { subdir: 'gateway/data' }, config), /never readable by tools/);
      await assert.rejects(() => executeTool('list_workspace_files', { subdir: '.git' }, config), /never readable by tools/);
    }
  } finally {
    fs.rmSync(workspaceDir, { recursive: true, force: true });
  }
});

test('odd tool arguments are clamped instead of crashing', async () => {
  const workspaceDir = tmpDir('ink-ws-');
  fs.writeFileSync(path.join(workspaceDir, 'notes.txt'), 'hello world');
  try {
    const config = { accessLevel: 'workspace', workspaceDir };
    const small = await executeTool('analyze_text_file', { relative_path: 'notes.txt', max_bytes: -5 }, config);
    assert.equal(small.content, 'h');
    assert.equal(small.truncated, true);
    const whole = await executeTool('analyze_text_file', { relative_path: 'notes.txt', max_bytes: 'lots' }, config);
    assert.equal(whole.content, 'hello world');
    await assert.rejects(() => executeTool('analyze_text_file', { relative_path: '.' }, config), /not a regular file/);
    await assert.rejects(() => executeTool('analyze_text_file', { relative_path: 'missing.txt' }, config), /No such file/);
    await assert.rejects(() => executeTool('analyze_text_file', { relative_path: 'a\u0000b' }, config), /No such file/);
    await assert.rejects(() => executeTool('delete_everything', {}, config), /Unknown tool/);
  } finally {
    fs.rmSync(workspaceDir, { recursive: true, force: true });
  }
});

test('the gateway listens on loopback unless the configuration opts in to more', () => {
  assert.deepEqual(listenAddress({}), { host: '127.0.0.1', port: 8787 });
  assert.deepEqual(listenAddress({ INK_GATEWAY_HOST: ' ', INK_GATEWAY_PORT: '' }), { host: '127.0.0.1', port: 8787 });
  assert.deepEqual(listenAddress({ INK_GATEWAY_HOST: '0.0.0.0', INK_GATEWAY_PORT: '9000' }), { host: '0.0.0.0', port: 9000 });
  for (const port of ['abc', '0', '-1', '70000', '87.5']) {
    assert.equal(listenAddress({ INK_GATEWAY_PORT: port }).port, 8787, port);
  }
  assert.equal(isLoopbackHost('127.0.0.1'), true);
  assert.equal(isLoopbackHost('::1'), true);
  assert.equal(isLoopbackHost('LocalHost'), true);
  assert.equal(isLoopbackHost('0.0.0.0'), false);
  assert.equal(isLoopbackHost('192.168.1.20'), false);
});

test('startup warnings name each unsafe setting without printing a secret', () => {
  const token = '0123456789abcdef0123456789abcdef';
  assert.deepEqual(startupWarnings({ env: { INK_GATEWAY_TOKEN: token }, host: '127.0.0.1', port: 8787, tlsInfo: null }), []);

  const lan = startupWarnings({ env: { INK_GATEWAY_TOKEN: token }, host: '0.0.0.0', port: 8787, tlsInfo: null });
  assert.equal(lan.length, 1);
  assert.match(lan[0], /without TLS/);
  assert.match(lan[0], /unencrypted/);
  assert.equal(lan[0].includes(token), false);

  const trusted = { selfSigned: false, expired: false, validTo: 'later' };
  assert.deepEqual(startupWarnings({ env: { INK_GATEWAY_TOKEN: token }, host: '0.0.0.0', port: 8787, tlsInfo: trusted }), []);

  const placeholder = startupWarnings({ env: { INK_GATEWAY_TOKEN: PLACEHOLDER }, host: '127.0.0.1', port: 8787, tlsInfo: null });
  assert.match(placeholder[0], /placeholder/);
  assert.match(startupWarnings({ env: {}, host: '127.0.0.1', port: 8787, tlsInfo: null })[0], /INK_GATEWAY_TOKEN missing/);

  const badPort = startupWarnings({ env: { INK_GATEWAY_TOKEN: token, INK_GATEWAY_PORT: 'abc' }, host: '127.0.0.1', port: 8787, tlsInfo: null });
  assert.match(badPort[0], /Invalid INK_GATEWAY_PORT/);

  const badCert = startupWarnings({ env: { INK_GATEWAY_TOKEN: token }, host: '0.0.0.0', port: 8787, tlsInfo: { selfSigned: true, expired: true, validTo: 'Jan 1 2020' } });
  assert.match(badCert[0], /self-signed/);
  assert.match(badCert[1], /expired/);
});

test('half a TLS configuration is refused instead of falling back to plain HTTP', () => {
  assert.equal(loadTlsOptions({}), null);
  assert.throws(() => loadTlsOptions({ INK_TLS_CERT: '/tmp/cert.pem' }), /must both be set/);
  assert.throws(() => loadTlsOptions({ INK_TLS_KEY: '/tmp/key.pem' }), /must both be set/);
  assert.throws(() => loadTlsOptions({ INK_TLS_CERT: '/nonexistent/cert.pem', INK_TLS_KEY: '/nonexistent/key.pem' }), /Cannot read the TLS files/);
  const dataDir = tmpDir();
  try {
    assert.throws(() => createGatewayServer({ dataDir, env: { INK_TLS_CERT: '/nonexistent/cert.pem' } }), /must both be set/);
  } finally {
    fs.rmSync(dataDir, { recursive: true, force: true });
  }
});

test('TLS serves HTTPS and a self-signed certificate is flagged', async (t) => {
  const dir = tmpDir('ink-tls-');
  const certPath = path.join(dir, 'cert.pem');
  const keyPath = path.join(dir, 'key.pem');
  try {
    execFileSync('/usr/bin/openssl', ['req', '-x509', '-newkey', 'rsa:2048', '-nodes', '-keyout', keyPath, '-out', certPath, '-days', '1', '-subj', '/CN=localhost'], { stdio: 'ignore', timeout: 20_000 });
  } catch {
    fs.rmSync(dir, { recursive: true, force: true });
    t.skip('openssl is not available to make a test certificate');
    return;
  }
  const gateway = await startGateway({ INK_TLS_CERT: certPath, INK_TLS_KEY: keyPath });
  try {
    assert.equal(gateway.isTls, true);
    assert.equal(gateway.tlsInfo.selfSigned, true);
    assert.equal(gateway.tlsInfo.expired, false);
    assert.match(gateway.tlsInfo.fingerprint256, /^([0-9A-F]{2}:){31}[0-9A-F]{2}$/);
    const warnings = startupWarnings({ env: { INK_GATEWAY_TOKEN: gateway.secret }, host: '0.0.0.0', port: gateway.port, tlsInfo: gateway.tlsInfo });
    assert.equal(warnings.length, 1);
    assert.match(warnings[0], /self-signed/);
    const status = await new Promise((resolve, reject) => {
      https.get(`https://127.0.0.1:${gateway.port}/health`, { rejectUnauthorized: false }, (res) => {
        res.resume();
        res.on('end', () => resolve(res.statusCode));
      }).on('error', reject);
    });
    assert.equal(status, 200);
    // Plain HTTP on the same port must not be answered.
    await assert.rejects(() => fetch(`http://127.0.0.1:${gateway.port}/health`));
  } finally {
    await gateway.close();
    fs.rmSync(dir, { recursive: true, force: true });
  }
});

test('configured secrets are stripped from text before it is stored, sent or logged', () => {
  const env = { OPENAI_API_KEY: 'sk-test-0123456789', INK_GATEWAY_TOKEN: 'pairing-secret-0123456789', OPENAI_MODEL: 'gpt-4.1', TINY_TOKEN: 'abc' };
  const redacted = redactSecrets('Incorrect key sk-test-0123456789 for gpt-4.1 (pairing-secret-0123456789) abc', env);
  assert.equal(redacted, 'Incorrect key [redacted] for gpt-4.1 ([redacted]) abc');
});

test('env files accept quoted values and never override the real environment', () => {
  const dir = tmpDir('ink-env-');
  const file = path.join(dir, 'gateway.conf');
  fs.writeFileSync(file, [
    '# comment',
    'INK_TEST_PLAIN=plain value',
    'INK_TEST_DOUBLE="double quoted"',
    "INK_TEST_SINGLE='single quoted'",
    'INK_TEST_MISMATCH="kept as is\'',
    'INK_TEST_EXISTING=from file',
    'not a setting',
    '',
  ].join('\n'));
  const keys = ['INK_TEST_PLAIN', 'INK_TEST_DOUBLE', 'INK_TEST_SINGLE', 'INK_TEST_MISMATCH', 'INK_TEST_EXISTING'];
  process.env.INK_TEST_EXISTING = 'from environment';
  try {
    loadEnvFile(file);
    loadEnvFile(path.join(dir, 'missing.conf'));
    assert.equal(process.env.INK_TEST_PLAIN, 'plain value');
    assert.equal(process.env.INK_TEST_DOUBLE, 'double quoted');
    assert.equal(process.env.INK_TEST_SINGLE, 'single quoted');
    assert.equal(process.env.INK_TEST_MISMATCH, '"kept as is\'');
    assert.equal(process.env.INK_TEST_EXISTING, 'from environment');
  } finally {
    for (const key of keys) delete process.env[key];
    fs.rmSync(dir, { recursive: true, force: true });
  }
});
