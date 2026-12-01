import crypto from 'node:crypto';
import fs from 'node:fs';

const MIN_TOKEN_LENGTH = 16;

/**
 * A pairing secret counts only when it is long enough and is not the template placeholder,
 * so a copied-but-unedited gateway.conf never accepts a publicly known secret.
 */
export function isUsableToken(token) {
  return typeof token === 'string' && token.length >= MIN_TOKEN_LENGTH && !/^replace-with/i.test(token);
}

/**
 * Constant-time bearer token verification.
 * Rejects unauthenticated requests so the gateway never exposes an open remote shell.
 */
export function verifyBearerToken(req, expectedToken) {
  if (!isUsableToken(expectedToken)) {
    return false;
  }
  const header = req.headers['authorization'];
  if (typeof header !== 'string' || !header.startsWith('Bearer ')) {
    return false;
  }
  const provided = header.slice('Bearer '.length).trim();
  // Compare fixed-length digests so neither the content nor the length of the secret leaks through timing.
  const digest = (value) => crypto.createHash('sha256').update(value, 'utf8').digest();
  return crypto.timingSafeEqual(digest(provided), digest(expectedToken));
}

/**
 * Loads the TLS key/cert for HTTPS, or returns null when TLS is not configured.
 * A half-configured or unreadable pair throws: falling back to plain HTTP would silently
 * drop the encryption the owner asked for.
 */
export function loadTlsOptions(env = process.env) {
  const certPath = env.INK_TLS_CERT;
  const keyPath = env.INK_TLS_KEY;
  if (!certPath && !keyPath) return null;
  if (!certPath || !keyPath) {
    throw new Error('INK_TLS_CERT and INK_TLS_KEY must both be set (or both left out).');
  }
  try {
    return {
      cert: fs.readFileSync(certPath),
      key: fs.readFileSync(keyPath),
    };
  } catch (err) {
    throw new Error(`Cannot read the TLS files named by INK_TLS_CERT / INK_TLS_KEY (${err.code || err.message}).`);
  }
}

/**
 * Facts about the served certificate that decide whether the tablet will accept it.
 * The Ink app trusts only publicly trusted certificates, so a self-signed one is refused.
 */
export function describeTlsCertificate(certPem) {
  const cert = new crypto.X509Certificate(certPem);
  return {
    names: cert.subjectAltName || cert.subject,
    validTo: cert.validTo,
    expired: Date.parse(cert.validTo) < Date.now(),
    selfSigned: cert.issuer === cert.subject,
    fingerprint256: cert.fingerprint256,
  };
}

/**
 * Removes configured secrets (API keys, the pairing secret) from text that is about to be
 * logged, stored in a task file or sent to the tablet, in case an upstream error echoes one.
 */
export function redactSecrets(text, env = process.env) {
  let out = String(text);
  for (const [key, value] of Object.entries(env)) {
    if (/(_API_KEY|_TOKEN)$/.test(key) && typeof value === 'string' && value.length >= 8) {
      out = out.replaceAll(value, '[redacted]');
    }
  }
  return out;
}

/**
 * Loads a simple KEY=VALUE env file without mutating existing process.env values.
 * One pair of surrounding quotes is removed; inline comments are not supported.
 */
export function loadEnvFile(filePath) {
  if (!fs.existsSync(filePath)) return;
  const lines = fs.readFileSync(filePath, 'utf8').split(/\r?\n/);
  for (const raw of lines) {
    const line = raw.trim();
    if (!line || line.startsWith('#')) continue;
    const eq = line.indexOf('=');
    if (eq <= 0) continue;
    const key = line.slice(0, eq).trim();
    let val = line.slice(eq + 1).trim();
    const quoted = val.match(/^(["'])(.*)\1$/);
    if (quoted) val = quoted[2];
    if (!(key in process.env)) {
      process.env[key] = val;
    }
  }
}
