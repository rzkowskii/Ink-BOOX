import { execFileSync, spawn } from 'node:child_process';
import fs from 'node:fs';
import os from 'node:os';
import path from 'node:path';

/**
 * Permission-tiered tool runner for the Mac gateway.
 * - isolated: no file tools. web_search, plus run_python only inside the macOS sandbox below.
 * - workspace: read files inside INK_WORKSPACE_DIR (symlinks resolved, credential files refused).
 * - mac_full: read files anywhere the Mac user can, except credential files and gateway data.
 * run_python is confined by Seatbelt at every level: no network, no reads of the home folder,
 * /Users, /Volumes or temp folders, no other programs, writes only in its own temp directory,
 * SIGKILL at the timeout. When that sandbox cannot be proven to work, the tool does not exist.
 * Any unrecognised access level is treated as isolated. Untrusted web/model content never
 * escalates permissions.
 */
const ACCESS_LEVELS = ['isolated', 'workspace', 'mac_full'];

export function normalizeAccessLevel(raw) {
  const level = String(raw ?? '').trim().toLowerCase();
  return ACCESS_LEVELS.includes(level) ? level : 'isolated';
}

const WEB_SEARCH_TIMEOUT_MS = 15_000;
const MAX_PYTHON_OUTPUT_BYTES = 512 * 1024;
const SANDBOX_EXEC = '/usr/bin/sandbox-exec';

// Later rules win, so each allow must follow the deny it narrows (BOX lives inside /private/var/folders).
// /private/var/db stays readable (time zones) and the two mach services are what pwd/getpass need;
// widening the mach list would re-open the clipboard.
const SANDBOX_PROFILE = `(version 1)(allow default)
(deny network*)
(deny file-read* (subpath "/Users") (subpath (param "HOME_DIR")) (subpath "/Volumes") (subpath "/private/var/folders") (subpath "/private/tmp") (subpath "/private/var/tmp") (subpath "/Library/Keychains") (subpath "/opt/homebrew/etc"))
(allow file-read* (subpath (param "BOX")) (subpath (param "PYPREFIX")))
(deny file-write*)
(allow file-write* (subpath (param "BOX")) (literal "/dev/null"))
(deny mach-lookup)
(allow mach-lookup (global-name "com.apple.system.opendirectoryd.libinfo") (global-name "com.apple.system.notification_center"))
(deny lsopen)(deny appleevent-send)
(deny process-exec*)
(allow process-exec* (subpath (param "PYPREFIX")) (literal (param "PYEXE")))
(deny signal)(allow signal (target self))
(deny process-fork)`;

const SANDBOX_SELF_TEST = `import os, sys
try:
    os.listdir(sys.argv[1])
except PermissionError:
    print("contained")
`;

// Credential stores and the gateway's own configuration are never tool-readable, at any access level.
// Known credential stores are refused; mac_full can still read other secrets in the home folder.
const PROTECTED_NAME = /^(gateway\.conf|.*\.env|\.env(\..*)?|keystore\.properties|local\.properties|.*\.(jks|keystore|pem|key|p12)|\.git|\.ssh|\.ink-signing|id_[a-z0-9]+|\.(aws|docker|gnupg|kube|azure|netrc|npmrc|pypirc|git-credentials|password-store)|Keychains|.*\.keychain(-db)?|credentials|gcloud|gh)$/i;

function isInside(target, base) {
  return target === base || target.startsWith(base.endsWith(path.sep) ? base : base + path.sep);
}

function clampInt(value, fallback, min, max) {
  const n = Number(value);
  return Math.min(Math.max(Number.isFinite(n) ? Math.trunc(n) : fallback, min), max);
}

function pythonEnv(box) {
  return { PATH: '/usr/bin:/bin', HOME: box, TMPDIR: box, PYTHONDONTWRITEBYTECODE: '1' };
}

function sandboxArgs({ exe, prefix, home }, box, pythonArgs) {
  // Paths travel as -D parameters, never spliced into the profile text.
  return ['-D', `BOX=${box}`, '-D', `PYPREFIX=${prefix}`, '-D', `PYEXE=${exe}`, '-D', `HOME_DIR=${home}`, '-p', SANDBOX_PROFILE, exe, ...pythonArgs];
}

function probePythonSandbox(configuredBin) {
  if (process.platform !== 'darwin' || !fs.existsSync(SANDBOX_EXEC)) return null;
  const bin = [configuredBin, '/opt/homebrew/bin/python3', '/usr/bin/python3'].find((candidate) => candidate && fs.existsSync(candidate));
  if (!bin) return null;
  const options = { encoding: 'utf8', timeout: 10_000, stdio: ['ignore', 'pipe', 'ignore'], env: pythonEnv(os.tmpdir()) };
  try {
    // Resolve the real interpreter: /usr/bin/python3 is an xcrun shim that cannot run inside the sandbox.
    const [exe, prefix] = execFileSync(bin, ['-I', '-c', 'import sys,os;print(os.path.realpath(sys.executable));print(os.path.realpath(sys.base_prefix))'], options).trim().split('\n');
    const home = fs.realpathSync(os.homedir());
    // The interpreter prefix is readable inside the sandbox, so it must not contain the home folder.
    if (!exe || !prefix || isInside(home, prefix)) return null;
    const sandbox = { exe, prefix, home };
    // Offer the tool only after the profile has demonstrably blocked a read of the home folder.
    const verdict = execFileSync(SANDBOX_EXEC, sandboxArgs(sandbox, '/var/empty', ['-I', '-c', SANDBOX_SELF_TEST, home]), options);
    return verdict.trim() === 'contained' ? sandbox : null;
  } catch {
    return null;
  }
}

const sandboxByBin = new Map();

/** Returns the confined interpreter for run_python, or null. There is no unsandboxed fallback. */
function pythonSandbox(env) {
  if (/^(0|false|off|no)$/i.test(String(env.INK_ENABLE_PYTHON ?? '').trim())) return null;
  const configuredBin = env.INK_PYTHON_BIN || '';
  if (!sandboxByBin.has(configuredBin)) sandboxByBin.set(configuredBin, probePythonSandbox(configuredBin));
  return sandboxByBin.get(configuredBin);
}

export function isPythonAvailable(env = process.env) {
  return Boolean(pythonSandbox(env));
}

export function getToolDefinitions(accessLevel = 'isolated', env = process.env) {
  const tools = [
    {
      name: 'web_search',
      description: 'Search the web for current facts and return titles, snippets, and source URLs.',
      parameters: {
        type: 'object',
        properties: {
          query: { type: 'string', description: 'Search query' },
          max_results: { type: 'integer', description: 'Max results (1-8)', default: 5 },
        },
        required: ['query'],
      },
    },
  ];

  if (pythonSandbox(env)) {
    tools.push({
      name: 'run_python',
      description: 'Run Python 3 (standard library only) in a locked-down sandbox for calculations and data analysis. No network, no access to the user\'s files, and no other programs: subprocess, pip and curl fail with PermissionError, so do not retry them. Files can only be written in the working directory, which is deleted afterwards. The script is killed at the timeout.',
      parameters: {
        type: 'object',
        properties: {
          code: { type: 'string', description: 'Python 3 source code to run' },
          timeout_ms: { type: 'integer', description: 'Timeout in ms (max 30000)', default: 10000 },
        },
        required: ['code'],
      },
    });
  }

  if (normalizeAccessLevel(accessLevel) !== 'isolated') {
    tools.push(
      {
        name: 'analyze_text_file',
        description: 'Inspect and summarize a text, markdown, JSON, or CSV file within permitted directories.',
        parameters: {
          type: 'object',
          properties: {
            relative_path: { type: 'string', description: 'Path relative to workspace root' },
            max_bytes: { type: 'integer', default: 32768 },
          },
          required: ['relative_path'],
        },
      },
      {
        name: 'list_workspace_files',
        description: 'List files in the configured workspace directory.',
        parameters: {
          type: 'object',
          properties: {
            subdir: { type: 'string', default: '' },
          },
        },
      },
    );
  }

  return tools;
}

function resolvePermittedPath(relPath, accessLevel, config) {
  if (accessLevel === 'isolated') {
    throw new Error('Workspace file access is disabled in isolated access level.');
  }
  const escapes = new Error('Requested path escapes permitted workspace directory.');
  // Only an explicit mac_full skips containment; every other value is held inside the workspace.
  const contained = accessLevel !== 'mac_full';
  let base;
  try {
    base = fs.realpathSync(path.resolve(config.workspaceDir || process.cwd()));
  } catch {
    throw new Error('The configured workspace directory does not exist.');
  }
  const requested = path.resolve(base, String(relPath || '.'));
  if (contained && !isInside(requested, base)) throw escapes;
  let target;
  try {
    // Check the real location, so a symlink inside the workspace cannot point the tool elsewhere.
    target = fs.realpathSync(requested);
  } catch {
    throw new Error('No such file or directory.');
  }
  if (contained && !isInside(target, base)) throw escapes;
  const inGatewayData = config.dataDir && fs.existsSync(config.dataDir) && isInside(target, fs.realpathSync(config.dataDir));
  if (inGatewayData || target.split(path.sep).some((segment) => PROTECTED_NAME.test(segment))) {
    throw new Error('That path holds credentials or gateway data and is never readable by tools.');
  }
  return target;
}

function runSandboxedPython(sandbox, box, timeoutMs, signal) {
  return new Promise((resolve) => {
    const child = spawn(SANDBOX_EXEC, sandboxArgs(sandbox, box, ['-I', 'main.py']), {
      cwd: box,
      env: pythonEnv(box),
      // Own process group: the kill below reaches the script (the sandbox refuses child processes).
      detached: true,
      stdio: ['ignore', 'pipe', 'pipe'],
    });
    let stdout = '';
    let stderr = '';
    let outputBytes = 0;
    let stopReason = '';
    const killGroup = () => {
      try {
        process.kill(-child.pid, 'SIGKILL');
      } catch {
        // Group already gone
      }
    };
    const stop = (reason) => {
      stopReason ||= reason;
      killGroup();
    };
    const timer = setTimeout(() => stop(`Timed out after ${timeoutMs} ms`), timeoutMs);
    const onAbort = () => stop('Cancelled');
    signal?.addEventListener('abort', onAbort, { once: true });
    const collect = (isStderr) => (chunk) => {
      outputBytes += chunk.length;
      if (outputBytes > MAX_PYTHON_OUTPUT_BYTES) return stop('Output limit (512 KB) exceeded');
      if (isStderr) stderr += chunk;
      else stdout += chunk;
    };
    child.stdout.setEncoding('utf8').on('data', collect(false));
    child.stderr.setEncoding('utf8').on('data', collect(true));
    const finish = (exitCode, note) => {
      clearTimeout(timer);
      signal?.removeEventListener('abort', onAbort);
      resolve({ exitCode, stdout, stderr: [stderr, note].filter(Boolean).join('\n') });
    };
    child.once('error', (err) => finish(1, err.message));
    // A forked child can outlive the script and hold the pipes open; reap it so 'close' arrives.
    child.once('exit', killGroup);
    child.once('close', (code) => finish(stopReason ? 1 : code ?? 1, stopReason));
  });
}

export async function executeTool(name, args, config, signal = config.signal) {
  const accessLevel = normalizeAccessLevel(config.accessLevel);
  const env = config.env || process.env;

  switch (name) {
    case 'web_search': {
      const query = String(args?.query || '').trim();
      const maxResults = clampInt(args?.max_results, 5, 1, 8);
      if (!query) throw new Error('web_search requires a non-empty query');
      const url = `https://html.duckduckgo.com/html/?q=${encodeURIComponent(query)}`;
      const res = await fetch(url, {
        headers: { 'User-Agent': 'InkGateway/1.0 (Personal Research)' },
        signal: AbortSignal.any([signal, AbortSignal.timeout(WEB_SEARCH_TIMEOUT_MS)].filter(Boolean)),
      });
      if (!res.ok) {
        throw new Error(`Search HTTP ${res.status}`);
      }
      const html = await res.text();
      const results = [];
      const regex = /<a[^>]+class="result__a"[^>]+href="([^"]+)"[^>]*>([\s\S]*?)<\/a>[\s\S]*?<a[^>]+class="result__snippet"[^>]*>([\s\S]*?)<\/a>/g;
      let match;
      while ((match = regex.exec(html)) !== null && results.length < maxResults) {
        let href = match[1];
        const uddg = href.match(/uddg=([^&]+)/);
        if (uddg) href = decodeURIComponent(uddg[1]);
        const title = match[2].replace(/<[^>]+>/g, '').replace(/\s+/g, ' ').trim();
        const snippet = match[3].replace(/<[^>]+>/g, '').replace(/\s+/g, ' ').trim();
        results.push({ title, url: href, snippet });
      }
      return { query, results };
    }

    case 'run_python': {
      signal?.throwIfAborted();
      const sandbox = pythonSandbox(env);
      if (!sandbox) throw new Error('run_python unavailable: sandbox not available');
      const code = String(args?.code || '');
      if (!code.trim()) throw new Error('run_python requires code');
      const timeoutMs = clampInt(args?.timeout_ms, 10000, 500, 30000);
      // Seatbelt matches resolved paths, and os.tmpdir() is a symlink into /private.
      const box = fs.realpathSync(fs.mkdtempSync(path.join(os.tmpdir(), 'ink-py-')));
      fs.writeFileSync(path.join(box, 'main.py'), code, 'utf8');
      try {
        const { exitCode, stdout, stderr } = await runSandboxedPython(sandbox, box, timeoutMs, signal);
        const createdFiles = fs
          .readdirSync(box)
          .filter((f) => f !== 'main.py')
          .map((f) => ({
            name: f,
            // lstat: a symlink the script left behind must not be followed out of the sandbox.
            sizeBytes: fs.lstatSync(path.join(box, f)).size,
          }));
        return { exitCode, stdout: stdout.slice(0, 16000), stderr: stderr.slice(0, 4000), createdFiles };
      } finally {
        fs.rmSync(box, { recursive: true, force: true });
      }
    }

    case 'analyze_text_file': {
      const target = resolvePermittedPath(args?.relative_path, accessLevel, config);
      const maxBytes = clampInt(args?.max_bytes, 32768, 1, 131072);
      // O_NOFOLLOW: the path was resolved above, so a link here means it was swapped since.
      const fd = fs.openSync(target, fs.constants.O_RDONLY | fs.constants.O_NOFOLLOW);
      try {
        const stat = fs.fstatSync(fd);
        if (!stat.isFile()) throw new Error('Target is not a regular file');
        const buf = Buffer.alloc(Math.min(stat.size, maxBytes));
        fs.readSync(fd, buf, 0, buf.length, 0);
        return {
          path: args.relative_path,
          sizeBytes: stat.size,
          truncated: stat.size > maxBytes,
          content: buf.toString('utf8'),
        };
      } finally {
        fs.closeSync(fd);
      }
    }

    case 'list_workspace_files': {
      const target = resolvePermittedPath(args?.subdir || '', accessLevel, config);
      const entries = fs
        .readdirSync(target, { withFileTypes: true })
        .filter((e) => !PROTECTED_NAME.test(e.name))
        .slice(0, 200);
      return {
        directory: args?.subdir || '.',
        entries: entries.map((e) => ({
          name: e.name,
          type: e.isDirectory() ? 'dir' : 'file',
        })),
      };
    }

    default:
      throw new Error(`Unknown tool: ${name}`);
  }
}
