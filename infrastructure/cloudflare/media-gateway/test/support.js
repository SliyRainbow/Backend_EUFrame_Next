import { createHash, createHmac } from 'node:crypto';
import { MediaDownload } from '../src/downloads.js';

export const SECRET_BYTES = Buffer.from(Array.from({ length: 32 }, (_, index) => index + 1));
export const SECRET = SECRET_BYTES.toString('base64');
export const HOST = 'file.eqmemory.cn';
export const SITE = 'https://eqmemory.cn';
export const SESSION = 'sZ0wJ8m2Qy3vX1tK7pL4nR9cF6hD5bG2aE8uW0iO3yT';

/** Signs links the way the backend's WorkerGatewaySigner does. */
export function binding(session = SESSION) {
  return createHash('sha256').update(`EUFRAME-MEDIA-SESSION-V1\n${session}`, 'utf8').digest('base64url');
}

export function signedUrl(key, {
  expires = Math.floor(Date.now() / 1000) + 1800,
  session = SESSION,
  filename,
  kid = 'k1',
  secret = SECRET_BYTES,
  host = HOST,
  nonce = filename == null ? null : 'AAECAwQFBgcICQoLDA0ODw',
} = {}) {
  const path = `/v2/o/${Buffer.from(key, 'utf8').toString('base64url')}`;
  const sessionBinding = binding(session);
  const attachment = filename != null;
  const input = [
    nonce ? 'EUFRAME-MEDIA-DOWNLOAD-V3' : 'EUFRAME-MEDIA-V2', host, path, String(expires), sessionBinding,
    attachment ? 'attachment' : 'inline', attachment ? filename : '',
    ...(nonce ? [nonce] : []),
  ].join('\n');
  const params = new URLSearchParams({ e: String(expires), b: sessionBinding, k: kid });
  if (attachment) {
    params.set('d', '1');
    params.set('n', Buffer.from(filename, 'utf8').toString('base64url'));
    if (nonce) params.set('j', nonce);
  }
  params.set('s', createHmac('sha256', secret).update(input, 'utf8').digest('base64url'));
  return `https://${host}${path}?${params}`;
}

/** Headers a browser sends when a page of the site embeds the file. */
export function embedded(dest = 'image', extra = {}) {
  return { Cookie: `euframe_media=${SESSION}`, 'Sec-Fetch-Site': 'same-site', 'Sec-Fetch-Mode': 'no-cors', 'Sec-Fetch-Dest': dest, ...extra };
}

/** Headers a browser sends when a page of the site navigates to a download. */
export function navigated(extra = {}) {
  return { Cookie: `euframe_media=${SESSION}`, 'Sec-Fetch-Site': 'same-site', 'Sec-Fetch-Mode': 'navigate', 'Sec-Fetch-Dest': 'document', ...extra };
}

class FakeR2Object {
  constructor(key, entry, bytes) {
    this.key = key;
    this.size = entry.bytes.length;
    this.etag = `etag-${entry.version ?? 1}`;
    this.httpEtag = `"${this.etag}"`;
    this.uploaded = new Date('2026-08-05T00:00:00Z');
    this.httpMetadata = { contentType: entry.contentType, ...entry.metadata };
    if (bytes) this.body = new Blob([bytes]).stream();
  }
}

export class FakeR2Bucket {
  constructor(entries = {}) {
    this.entries = new Map(Object.entries(entries));
    this.calls = { head: 0, get: 0 };
  }

  async head(key) {
    this.calls.head++;
    const entry = this.entries.get(key);
    return entry ? new FakeR2Object(key, entry) : null;
  }

  async get(key, options = {}) {
    this.calls.get++;
    const entry = this.entries.get(key);
    if (!entry) return null;
    const head = new FakeR2Object(key, entry);
    if (options.onlyIf?.etagMatches && options.onlyIf.etagMatches !== head.etag) return head;
    const bytes = options.range
      ? entry.bytes.slice(options.range.offset, options.range.offset + options.range.length)
      : entry.bytes;
    return new FakeR2Object(key, entry, bytes);
  }
}

/** Mirrors the parts of Cloudflare's cache.match that the gateway relies on. */
export class FakeEdgeCache {
  constructor() {
    this.entries = new Map();
    this.calls = { match: 0, put: 0 };
  }

  async match(request) {
    this.calls.match++;
    const entry = this.entries.get(request.url);
    if (!entry) return undefined;
    const headers = new Headers(entry.headers);
    if (request.headers.get('If-None-Match') === headers.get('ETag')) return new Response(null, { status: 304, headers });
    const range = /^bytes=(\d+)-(\d*)$/.exec(request.headers.get('Range') || '');
    if (range) {
      const start = Number(range[1]);
      const end = range[2] === '' ? entry.bytes.length - 1 : Math.min(Number(range[2]), entry.bytes.length - 1);
      headers.set('Content-Range', `bytes ${start}-${end}/${entry.bytes.length}`);
      headers.set('Content-Length', String(end - start + 1));
      return new Response(entry.bytes.slice(start, end + 1), { status: 206, headers });
    }
    return new Response(entry.bytes, { status: 200, headers });
  }

  async put(request, response) {
    this.calls.put++;
    this.entries.set(request.url, { headers: [...response.headers], bytes: new Uint8Array(await response.arrayBuffer()) });
  }
}

export function testEnv(bucket = new FakeR2Bucket(), overrides = {}) {
  return {
    MEDIA_BUCKET: bucket,
    MEDIA_GATEWAY_AUDIENCE: HOST,
    MEDIA_GATEWAY_TOKEN_KID: 'k1',
    MEDIA_GATEWAY_TOKEN_SECRET: SECRET,
    MEDIA_KEY_PREFIXES: 'uploads/',
    MEDIA_ALLOWED_ORIGINS: `${SITE},https://next.eqmemory.cn`,
    MEDIA_SESSION_COOKIE: 'euframe_media',
    MEDIA_INLINE_MAX_TTL_SECONDS: '28800',
    MEDIA_DOWNLOAD_MAX_TTL_SECONDS: '3600',
    MEDIA_CACHE_MAX_BYTES: '1024',
    MEDIA_DOWNLOADS: new FakeDownloads(),
    ...overrides,
  };
}

export class FakeDownloads {
  constructor() { this.objects = new Map(); this.calls = 0; }
  idFromName(name) { return name; }
  get(id) {
    if (!this.objects.has(id)) {
      const data = new Map();
      let pending = Promise.resolve();
      const ctx = {
        storage: { get: async key => data.get(key), put: async (key, value) => data.set(key, value),
          setAlarm: async () => {}, deleteAll: async () => data.clear() },
        blockConcurrencyWhile: callback => { pending = pending.catch(() => {}).then(callback); return pending; },
      };
      this.objects.set(id, new MediaDownload(ctx));
    }
    return { fetch: (url, options) => { this.calls++; return this.objects.get(id).fetch(new Request(url, options)); } };
  }
}

/** Collects waitUntil work so a test can await what the Worker finishes after responding. */
export function testContext() {
  const pending = [];
  return { pending, waitUntil: (promise) => pending.push(promise), settle: () => Promise.all(pending) };
}
