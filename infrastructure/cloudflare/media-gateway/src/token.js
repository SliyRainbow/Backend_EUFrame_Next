/**
 * Media gateway v2 links. The backend signs one object URL for one browser session:
 *
 *   /v2/o/<base64url(object key)>?e=<expires>&b=<binding>&k=<key id>&s=<signature>
 *   attachments add d=1 and n=<base64url(file name)>
 *
 * b is the session binding: base64url(SHA-256("EUFRAME-MEDIA-SESSION-V1\n" + session cookie)).
 * s is base64url(HMAC-SHA256(secret[k], signingInput(...))). Both sides must stay byte-identical
 * with WorkerGatewaySigner on the backend; test/token.test.js and WorkerGatewaySignerTest share a vector.
 */
const SIGNATURE_DOMAIN = 'EUFRAME-MEDIA-V2';
const DOWNLOAD_SIGNATURE_DOMAIN = 'EUFRAME-MEDIA-DOWNLOAD-V3';
const SESSION_DOMAIN = 'EUFRAME-MEDIA-SESSION-V1';
const MAX_KEY_BYTES = 1024;
const MAX_FILENAME_CHARS = 240;
const CLOCK_SKEW_SECONDS = 60;
const INLINE_PARAMS = 'b,e,k,s';
const ATTACHMENT_PARAMS = 'b,d,e,k,n,s';
const encoder = new TextEncoder();
const decoder = new TextDecoder('utf-8', { fatal: true });
const hmacKeys = new Map();

export class MediaTokenError extends Error {}

export function base64UrlEncode(bytes) {
  let binary = '';
  for (const byte of bytes) binary += String.fromCharCode(byte);
  return btoa(binary).replace(/\+/g, '-').replace(/\//g, '_').replace(/=+$/g, '');
}

export function base64UrlDecode(value) {
  if (typeof value !== 'string' || !/^[A-Za-z0-9_-]+$/.test(value) || value.length % 4 === 1) {
    throw new MediaTokenError('invalid base64url');
  }
  const standard = value.replace(/-/g, '+').replace(/_/g, '/');
  const bytes = Uint8Array.from(atob(standard + '='.repeat((4 - (standard.length % 4)) % 4)), (char) => char.charCodeAt(0));
  if (base64UrlEncode(bytes) !== value) throw new MediaTokenError('non-canonical base64url');
  return bytes;
}

function text(bytes, what) {
  try {
    return decoder.decode(bytes);
  } catch {
    throw new MediaTokenError(`invalid ${what}`);
  }
}

/** The value a link carries for the browser that holds this session cookie. */
export async function sessionBinding(sessionValue) {
  const digest = await crypto.subtle.digest('SHA-256', encoder.encode(`${SESSION_DOMAIN}\n${sessionValue}`));
  return base64UrlEncode(new Uint8Array(digest));
}

export function signingInput({ audience, path, expires, binding, filename, nonce }) {
  const attachment = filename != null;
  return [
    nonce ? DOWNLOAD_SIGNATURE_DOMAIN : SIGNATURE_DOMAIN, audience, path, String(expires), binding,
    attachment ? 'attachment' : 'inline', attachment ? filename : '',
    ...(nonce ? [nonce] : []),
  ].join('\n');
}

function singleValued(searchParams) {
  const params = new Map();
  for (const [name, value] of searchParams) {
    if (params.has(name)) throw new MediaTokenError('duplicate query parameter');
    params.set(name, value);
  }
  return params;
}

function secretFor(env, kid) {
  if (kid === env.MEDIA_GATEWAY_TOKEN_KID) return env.MEDIA_GATEWAY_TOKEN_SECRET;
  if (env.MEDIA_GATEWAY_PREVIOUS_TOKEN_KID && kid === env.MEDIA_GATEWAY_PREVIOUS_TOKEN_KID) {
    return env.MEDIA_GATEWAY_PREVIOUS_TOKEN_SECRET;
  }
  return null;
}

async function hmacKey(secret) {
  if (!hmacKeys.has(secret)) {
    if (typeof secret !== 'string' || !/^[A-Za-z0-9+/]+={0,2}$/.test(secret)) throw new MediaTokenError('invalid secret');
    const bytes = Uint8Array.from(atob(secret), (char) => char.charCodeAt(0));
    if (bytes.length < 32) throw new MediaTokenError('secret too short');
    // One active key plus one previous key during rotation.
    if (hmacKeys.size >= 2) hmacKeys.clear();
    hmacKeys.set(secret, crypto.subtle.importKey('raw', bytes, { name: 'HMAC', hash: 'SHA-256' }, false, ['verify']));
  }
  return hmacKeys.get(secret);
}

function maxTtl(env, attachment) {
  const ttl = Number(attachment ? env.MEDIA_DOWNLOAD_MAX_TTL_SECONDS || '3600' : env.MEDIA_INLINE_MAX_TTL_SECONDS || '28800');
  if (!Number.isSafeInteger(ttl) || ttl <= 0 || ttl > 86_400) throw new MediaTokenError('invalid ttl config');
  return ttl;
}

/**
 * Verify a v2 link against this deployment. Returns the object it grants; throws MediaTokenError
 * for anything malformed, expired, too long-lived or signed with another key.
 */
export async function verifyMediaToken(url, env, now = Math.floor(Date.now() / 1000)) {
  const match = /^\/v2\/o\/([A-Za-z0-9_-]{1,1400})$/.exec(url.pathname);
  if (!match) throw new MediaTokenError('invalid path');
  const keyBytes = base64UrlDecode(match[1]);
  if (keyBytes.length === 0 || keyBytes.length > MAX_KEY_BYTES) throw new MediaTokenError('invalid key length');
  const key = text(keyBytes, 'object key');

  const params = singleValued(url.searchParams);
  const attachment = params.has('d');
  const nonce = params.get('j');
  const expected = attachment ? (nonce ? 'b,d,e,j,k,n,s' : ATTACHMENT_PARAMS) : INLINE_PARAMS;
  if ([...params.keys()].sort().join(',') !== expected) {
    throw new MediaTokenError('invalid query');
  }
  if (attachment && params.get('d') !== '1') throw new MediaTokenError('invalid disposition');
  if (nonce && (!attachment || base64UrlDecode(nonce).length !== 16)) throw new MediaTokenError('invalid nonce');
  if (attachment && !nonce && env.MEDIA_REQUIRE_DOWNLOAD_NONCE === 'true') throw new MediaTokenError('download nonce required');
  const expiresText = params.get('e');
  if (!/^[1-9][0-9]{0,11}$/.test(expiresText)) throw new MediaTokenError('invalid expiry');
  const expires = Number(expiresText);
  const binding = params.get('b');
  if (!/^[A-Za-z0-9_-]{43}$/.test(binding)) throw new MediaTokenError('invalid binding');
  const kid = params.get('k');
  if (!/^[A-Za-z0-9_-]{1,32}$/.test(kid)) throw new MediaTokenError('invalid key id');
  const signature = base64UrlDecode(params.get('s'));
  if (signature.length !== 32) throw new MediaTokenError('invalid signature');
  let filename = null;
  if (attachment) {
    filename = text(base64UrlDecode(params.get('n')), 'file name');
    if (filename.length === 0 || filename.length > MAX_FILENAME_CHARS) throw new MediaTokenError('invalid file name');
  }

  if (expires <= now - CLOCK_SKEW_SECONDS) throw new MediaTokenError('expired');
  if (expires - now > maxTtl(env, attachment) + CLOCK_SKEW_SECONDS) throw new MediaTokenError('lifetime exceeded');

  // A gateway can have a primary hostname and explicitly configured transition
  // hostnames. The actual hostname is still signed: changing a link's host
  // never makes its existing signature valid on another entry point.
  const primaryAudience = String(env.MEDIA_GATEWAY_AUDIENCE || '').trim().toLowerCase();
  const audiences = new Set([primaryAudience,
    ...String(env.MEDIA_GATEWAY_ALTERNATE_AUDIENCES || '').split(',')]
    .map(value => String(value || '').trim().toLowerCase()).filter(Boolean));
  const audience = url.host.toLowerCase();
  if (!primaryAudience || !audiences.has(audience)) throw new MediaTokenError('invalid audience');
  const secret = secretFor(env, kid);
  if (!secret) throw new MediaTokenError('unknown key');
  const verified = await crypto.subtle.verify(
    'HMAC',
    await hmacKey(secret),
    signature,
    encoder.encode(signingInput({ audience, path: url.pathname, expires, binding, filename, nonce })),
  );
  if (!verified) throw new MediaTokenError('invalid signature');
  return { key, expires, binding, disposition: attachment ? 'attachment' : 'inline', filename,
    // The signature also identifies old in-flight links during a coordinated rollout.
    downloadId: attachment ? params.get('s') : null };
}
