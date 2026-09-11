const VERSION = 'v1';
const MAX_TOKEN_LENGTH = 12_000;
const MAX_KEY_BYTES = 1024;
const MAX_FILENAME_LENGTH = 240;
const CLOCK_SKEW_SECONDS = 60;
const encoder = new TextEncoder();
const decoder = new TextDecoder('utf-8', { fatal: true });

export class MediaTokenError extends Error {}

function base64UrlEncode(bytes) {
  let binary = '';
  for (const byte of bytes) binary += String.fromCharCode(byte);
  return btoa(binary).replace(/\+/g, '-').replace(/\//g, '_').replace(/=+$/g, '');
}

function base64UrlDecode(value) {
  if (!/^[A-Za-z0-9_-]+$/.test(value) || value.length % 4 === 1) {
    throw new MediaTokenError('invalid base64url');
  }
  const standard = value.replace(/-/g, '+').replace(/_/g, '/');
  const padded = standard + '='.repeat((4 - (standard.length % 4)) % 4);
  let binary;
  try {
    binary = atob(padded);
  } catch {
    throw new MediaTokenError('invalid base64url');
  }
  const bytes = Uint8Array.from(binary, (char) => char.charCodeAt(0));
  if (base64UrlEncode(bytes) !== value) throw new MediaTokenError('non-canonical base64url');
  return bytes;
}

function base64Secret(value) {
  if (typeof value !== 'string' || !/^[A-Za-z0-9+/]+={0,2}$/.test(value)) {
    throw new MediaTokenError('invalid secret');
  }
  let binary;
  try {
    binary = atob(value);
  } catch {
    throw new MediaTokenError('invalid secret');
  }
  const bytes = Uint8Array.from(binary, (char) => char.charCodeAt(0));
  if (bytes.length < 32) throw new MediaTokenError('secret too short');
  return bytes;
}

function pathForKey(key) {
  const bytes = encoder.encode(key);
  if (bytes.length === 0 || bytes.length > MAX_KEY_BYTES) throw new MediaTokenError('invalid key length');
  return `/v1/o/${base64UrlEncode(bytes)}`;
}

function positiveInteger(value) {
  return Number.isSafeInteger(value) && value > 0;
}

function allowedKeys(payload) {
  const expected = ['aud', 'cap', 'disp', 'exp', 'filename', 'iat', 'key', 'path'];
  return Object.keys(payload).sort().join(',') === expected.sort().join(',');
}

function tokenKey(env, kid) {
  if (kid === env.MEDIA_GATEWAY_TOKEN_KID) return env.MEDIA_GATEWAY_TOKEN_SECRET;
  if (kid === env.MEDIA_GATEWAY_PREVIOUS_TOKEN_KID) return env.MEDIA_GATEWAY_PREVIOUS_TOKEN_SECRET;
  return null;
}

function maxTtl(env, disposition) {
  const raw = disposition === 'attachment'
    ? env.MEDIA_DOWNLOAD_MAX_TTL_SECONDS || '300'
    : env.MEDIA_PREVIEW_MAX_TTL_SECONDS || '3600';
  const ttl = Number(raw);
  if (!positiveInteger(ttl) || ttl > 86_400) throw new MediaTokenError('invalid ttl config');
  return ttl;
}

export async function verifyMediaToken(token, url, env, now = Math.floor(Date.now() / 1000)) {
  if (typeof token !== 'string' || token.length === 0 || token.length > MAX_TOKEN_LENGTH) {
    throw new MediaTokenError('invalid token');
  }
  const parts = token.split('.');
  if (parts.length !== 4 || parts[0] !== VERSION || !/^[A-Za-z0-9_-]{1,32}$/.test(parts[1])) {
    throw new MediaTokenError('invalid token');
  }
  const [version, kid, payloadPart, signaturePart] = parts;
  const secretValue = tokenKey(env, kid);
  if (!secretValue) throw new MediaTokenError('unknown key');
  const signature = base64UrlDecode(signaturePart);
  if (signature.length !== 32) throw new MediaTokenError('invalid signature');

  const cryptoKey = await crypto.subtle.importKey(
    'raw',
    base64Secret(secretValue),
    { name: 'HMAC', hash: 'SHA-256' },
    false,
    ['verify'],
  );
  const signingInput = `${version}.${kid}.${payloadPart}`;
  const verified = await crypto.subtle.verify(
    'HMAC',
    cryptoKey,
    signature,
    encoder.encode(signingInput),
  );
  if (!verified) throw new MediaTokenError('invalid signature');

  let payload;
  try {
    payload = JSON.parse(decoder.decode(base64UrlDecode(payloadPart)));
  } catch {
    throw new MediaTokenError('invalid payload');
  }
  if (!payload || typeof payload !== 'object' || Array.isArray(payload) || !allowedKeys(payload)) {
    throw new MediaTokenError('invalid payload');
  }
  if (payload.aud !== env.MEDIA_GATEWAY_AUDIENCE || payload.aud !== url.host.toLowerCase()) {
    throw new MediaTokenError('invalid audience');
  }
  if (payload.path !== url.pathname || payload.cap !== 'read') throw new MediaTokenError('invalid scope');
  if (payload.disp !== 'inline' && payload.disp !== 'attachment') throw new MediaTokenError('invalid disposition');
  if (typeof payload.filename !== 'string' || payload.filename.length === 0 || payload.filename.length > MAX_FILENAME_LENGTH) {
    throw new MediaTokenError('invalid filename');
  }
  if (typeof payload.key !== 'string' || pathForKey(payload.key) !== payload.path) {
    throw new MediaTokenError('invalid object key');
  }
  if (!positiveInteger(payload.iat) || !positiveInteger(payload.exp) || payload.exp <= payload.iat) {
    throw new MediaTokenError('invalid time claims');
  }
  if (payload.iat > now + CLOCK_SKEW_SECONDS || payload.exp <= now - CLOCK_SKEW_SECONDS) {
    throw new MediaTokenError('expired token');
  }
  if (payload.exp - payload.iat > maxTtl(env, payload.disp)) throw new MediaTokenError('ttl exceeded');
  return payload;
}
