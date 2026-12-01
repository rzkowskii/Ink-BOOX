import assert from 'node:assert/strict';
import net from 'node:net';
import os from 'node:os';
import test from 'node:test';
import { executeTool, getToolDefinitions, isPythonAvailable } from '../src/tools.mjs';

const config = { accessLevel: 'isolated', workspaceDir: os.tmpdir(), env: {} };
// The sandbox cannot be nested inside a stricter outer sandbox (as in some CI runners);
// there the gateway withdraws run_python, and these tests have nothing to exercise.
const skip = isPythonAvailable(config.env) ? false : 'macOS sandbox for run_python is not available here';

function python(code, extra = {}, signal) {
  return executeTool('run_python', { code, ...extra }, config, signal);
}

test('run_python is withdrawn, not run unconfined, when it is switched off', async () => {
  for (const value of ['0', 'false', 'off', 'No']) {
    const env = { INK_ENABLE_PYTHON: value };
    assert.equal(isPythonAvailable(env), false);
    assert.equal(getToolDefinitions('mac_full', env).some((tool) => tool.name === 'run_python'), false);
    await assert.rejects(
      () => executeTool('run_python', { code: 'print(1)' }, { accessLevel: 'mac_full', workspaceDir: os.tmpdir(), env }),
      /run_python unavailable/,
    );
  }
});

test('run_python is offered at every tier only when the sandbox works', () => {
  for (const level of ['isolated', 'workspace', 'mac_full']) {
    assert.equal(getToolDefinitions(level, config.env).some((tool) => tool.name === 'run_python'), isPythonAvailable(config.env));
  }
});

test('sandboxed python computes, keeps local time and reports files it wrote', { skip }, async () => {
  const result = await python(`
import os, time, zoneinfo, tempfile, sqlite3
print(sum(range(1, 11)))
open('out.csv', 'w').write('a,b\\n1,2\\n')
os.symlink('/etc/hosts', 'link')
with tempfile.NamedTemporaryFile() as f:
    f.write(b'ok')
sqlite3.connect(':memory:').execute('select 1')
zoneinfo.ZoneInfo('Europe/London')
`);
  assert.equal(result.exitCode, 0, result.stderr);
  assert.equal(result.stdout.trim(), '55');
  const out = result.createdFiles.find((f) => f.name === 'out.csv');
  assert.equal(out.sizeBytes, 8);
  // The symlink is reported as itself, not followed to /etc/hosts.
  assert.equal(result.createdFiles.find((f) => f.name === 'link').sizeBytes, '/etc/hosts'.length);
});

test('sandboxed python cannot read the user\'s files', { skip }, async () => {
  const result = await python(`
import os
targets = [${JSON.stringify(os.homedir())}, os.path.join(${JSON.stringify(os.homedir())}, '.ssh'), '/Users', '/Volumes', '/private/tmp', '/private/var/tmp', '/var/tmp', '/Library/Keychains', ${JSON.stringify(process.cwd())}]
for target in targets:
    try:
        os.listdir(target)
        print('READ', target)
    except PermissionError:
        print('denied')
`);
  assert.equal(result.exitCode, 0, result.stderr);
  assert.deepEqual(result.stdout.trim().split('\n'), Array(9).fill('denied'));
});

test('sandboxed python cannot write outside its directory', { skip }, async () => {
  const result = await python(`
import os
for target in [os.path.join(${JSON.stringify(os.homedir())}, 'ink-sandbox-probe'), '/private/tmp/ink-sandbox-probe', '../ink-sandbox-probe']:
    try:
        open(target, 'w').close()
        print('WROTE', target)
    except PermissionError:
        print('denied')
`);
  assert.equal(result.exitCode, 0, result.stderr);
  assert.deepEqual(result.stdout.trim().split('\n'), ['denied', 'denied', 'denied']);
});

test('sandboxed python has no network, not even to this Mac', { skip }, async () => {
  const listener = net.createServer((socket) => socket.end());
  await new Promise((resolve) => listener.listen(0, '127.0.0.1', resolve));
  try {
    const result = await python(`
import socket
try:
    socket.create_connection(('127.0.0.1', ${listener.address().port}), 2)
    print('CONNECTED')
except PermissionError:
    print('denied')
try:
    socket.getaddrinfo('example.com', 443)
    print('RESOLVED')
except OSError:
    print('denied')
`);
    assert.equal(result.exitCode, 0, result.stderr);
    assert.deepEqual(result.stdout.trim().split('\n'), ['denied', 'denied']);
  } finally {
    await new Promise((resolve) => listener.close(resolve));
  }
});

test('sandboxed python cannot start other programs', { skip }, async () => {
  const result = await python(`
import subprocess
for cmd in (['/bin/ls'], ['/usr/bin/pbpaste'], ['/usr/bin/osascript', '-e', 'return 1'], ['/usr/bin/curl', 'https://example.com']):
    try:
        subprocess.run(cmd, capture_output=True, timeout=5)
        print('RAN', cmd[0])
    except PermissionError:
        print('denied')
`);
  assert.equal(result.exitCode, 0, result.stderr);
  assert.deepEqual(result.stdout.trim().split('\n'), Array(4).fill('denied'));
});

test('a script that ignores SIGTERM is still killed at the timeout', { skip, timeout: 10_000 }, async () => {
  const started = Date.now();
  const result = await python(`
import signal
signal.signal(signal.SIGTERM, signal.SIG_IGN)
print('started', flush=True)
while True:
    pass
`, { timeout_ms: 500 });
  assert.ok(Date.now() - started < 1500, `took ${Date.now() - started} ms`);
  assert.equal(result.exitCode, 1);
  assert.equal(result.stdout.trim(), 'started');
  assert.match(result.stderr, /Timed out after 500 ms/);
});

test('scripts cannot start child processes, so nothing outlives the timeout', { skip, timeout: 10_000 }, async () => {
  const started = Date.now();
  const result = await python(`
import os, subprocess
for attempt in (lambda: os.fork(), lambda: subprocess.run(['/bin/sleep', '30'])):
    try:
        attempt()
        print('started')
    except PermissionError:
        print('denied')
`, { timeout_ms: 8000 });
  assert.ok(Date.now() - started < 3000, `took ${Date.now() - started} ms`);
  assert.equal(result.exitCode, 0, result.stderr);
  assert.deepEqual(result.stdout.trim().split('\n'), ['denied', 'denied']);
});

test('scripts cannot signal the gateway or other processes', { skip, timeout: 10_000 }, async () => {
  const result = await python(`
import os, signal
try:
    os.kill(os.getppid(), 0)
    print('reached parent')
except PermissionError:
    print('denied')
signal.signal(signal.SIGALRM, lambda *a: print('self ok'))
os.kill(os.getpid(), signal.SIGALRM)
`, { timeout_ms: 5000 });
  assert.equal(result.exitCode, 0, result.stderr);
  assert.deepEqual(result.stdout.trim().split('\n'), ['denied', 'self ok']);
});

test('runaway output is cut off', { skip, timeout: 10_000 }, async () => {
  const result = await python(`
while True:
    print('x' * 1000)
`, { timeout_ms: 8000 });
  assert.equal(result.exitCode, 1);
  assert.match(result.stderr, /Output limit/);
  assert.ok(result.stdout.length <= 16000);
});

test('cancelling the task stops a running script', { skip, timeout: 10_000 }, async () => {
  const controller = new AbortController();
  const started = Date.now();
  setTimeout(() => controller.abort(), 200);
  const result = await python('import time\ntime.sleep(20)', { timeout_ms: 30000 }, controller.signal);
  assert.ok(Date.now() - started < 2000, `took ${Date.now() - started} ms`);
  assert.equal(result.exitCode, 1);
  assert.match(result.stderr, /Cancelled/);

  await assert.rejects(() => python('print(1)', {}, controller.signal), { name: 'AbortError' });
});

test('odd timeouts are clamped and empty code is refused', { skip, timeout: 10_000 }, async () => {
  const result = await python('print("ok")', { timeout_ms: 'soon' });
  assert.equal(result.stdout.trim(), 'ok');
  await assert.rejects(() => python('   '), /requires code/);
});
