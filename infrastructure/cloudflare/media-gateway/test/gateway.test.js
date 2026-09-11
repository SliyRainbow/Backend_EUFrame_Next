import assert from 'node:assert/strict';
import { createHmac } from 'node:crypto';
import test from 'node:test';
import worker from '../src/index.js';
import { issueGatewayUrl } from './issue-gateway-url.js';

const SECRET_BYTES = Buffer.from(Array.from({ length: 32 }, (_, index) => index + 1));
const SECRET = SECRET_BYTES.toString('base64');
const HOST = 'bucket.eqmemory.cn';

Object.assign(process.env, {
  MEDIA_DELIVERY_MODE: 'worker',
  MEDIA_GATEWAY_BASE_URL: `https://${HOST}`,
  MEDIA_GATEWAY_AUDIENCE: HOST,
  MEDIA_GATEWAY_TOKEN_KID: 'v1',
  MEDIA_GATEWAY_TOKEN_SECRET: SECRET,
});

class FakeR2Object {
  constructor(key, bytes, contentType, { body = true } = {}) {
    this.key = key;
    this.size = bytes.length;
    this.etag = `etag-${key.length}-${bytes.length}`;
    this.httpEtag = `"${this.etag}"`;
    this.uploaded = new Date('2026-08-05T00:00:00Z');
    this.httpMetadata = { contentType };
    if (body) this.body = new Blob([bytes]).stream();
  }

  writeHttpMetadata(headers) {
    headers.set('Content-Type', this.httpMetadata.contentType);
  }
}

class FakeR2Bucket {
  constructor(entries = {}) {
    this.entries = new Map(Object.entries(entries));
    this.calls = { head: 0, get: 0 };
  }

  async head(key) {
    this.calls.head++;
    const entry = this.entries.get(key);
    return entry ? new FakeR2Object(key, entry.bytes, entry.contentType, { body: false }) : null;
  }

  async get(key, options = {}) {
    this.calls.get++;
    const entry = this.entries.get(key);
    if (!entry) return null;
    const head = new FakeR2Object(key, entry.bytes, entry.contentType, { body: false });
    if (options.onlyIf?.etagMatches && options.onlyIf.etagMatches !== head.etag) return head;
    const bytes = options.range
      ? entry.bytes.slice(options.range.offset, options.range.offset + options.range.length)
      : entry.bytes;
    const object = new FakeR2Object(key, entry.bytes, entry.contentType);
    object.body = new Blob([bytes]).stream();
    return object;
  }
}

function env(bucket = new FakeR2Bucket()) {
  return {
    MEDIA_BUCKET: bucket,
    MEDIA_GATEWAY_AUDIENCE: HOST,
    MEDIA_GATEWAY_TOKEN_KID: 'v1',
    MEDIA_GATEWAY_TOKEN_SECRET: SECRET,
    MEDIA_ALLOWED_ORIGINS: 'https://go.eqmemory.cn,http://localhost:5173',
    MEDIA_PREVIEW_MAX_TTL_SECONDS: '3600',
    MEDIA_DOWNLOAD_MAX_TTL_SECONDS: '300',
  };
}

function signedUrl(key, options = {}) {
  return issueGatewayUrl(key, options).url;
}

function signPayload(payload, { kid = 'v1', secret = SECRET_BYTES } = {}) {
  const payloadPart = Buffer.from(JSON.stringify(payload), 'utf8').toString('base64url');
  const input = `v1.${kid}.${payloadPart}`;
  const signature = createHmac('sha256', secret).update(input, 'ascii').digest('base64url');
  return `${input}.${signature}`;
}

function payloadFor(key, overrides = {}) {
  const path = `/v1/o/${Buffer.from(key, 'utf8').toString('base64url')}`;
  const now = Math.floor(Date.now() / 1000);
  return {
    aud: HOST,
    path,
    key,
    cap: 'read',
    disp: 'inline',
    filename: 'video.mp4',
    iat: now,
    exp: now + 3600,
    ...overrides,
  };
}

async function invoke(url, options, testEnv) {
  return worker.fetch(new Request(url, options), testEnv);
}

const videoKey = 'content/42/2026/08/品牌 视频.mp4';
const videoBytes = new TextEncoder().encode('0123456789abcdefghijklmnopqrstuvwxyz');

function videoBucket() {
  return new FakeR2Bucket({
    [videoKey]: { bytes: videoBytes, contentType: 'video/mp4' },
  });
}

test('Node token is accepted by Worker and streams private R2 content', async () => {
  const bucket = videoBucket();
  const response = await invoke(
    signedUrl(videoKey, { disposition: 'inline', filename: '品牌 视频.mp4' }),
    { headers: { Origin: 'https://go.eqmemory.cn' } },
    env(bucket),
  );
  assert.equal(response.status, 200);
  assert.equal(await response.text(), new TextDecoder().decode(videoBytes));
  assert.equal(response.headers.get('content-type'), 'video/mp4');
  assert.match(response.headers.get('content-disposition'), /^inline;/);
  assert.equal(response.headers.get('access-control-allow-origin'), 'https://go.eqmemory.cn');
  assert.equal(response.headers.get('accept-ranges'), 'bytes');
  assert.equal(bucket.calls.get, 1);
});

test('HEAD returns metadata without an object body', async () => {
  const response = await invoke(signedUrl(videoKey), { method: 'HEAD' }, env(videoBucket()));
  assert.equal(response.status, 200);
  assert.equal(response.headers.get('content-length'), String(videoBytes.length));
  assert.equal(await response.text(), '');
});

test('closed, open, and suffix byte ranges return 206', async () => {
  const cases = [
    ['bytes=2-5', '2345', 'bytes 2-5/36'],
    ['bytes=30-', 'uvwxyz', 'bytes 30-35/36'],
    ['bytes=-4', 'wxyz', 'bytes 32-35/36'],
  ];
  for (const [range, expected, contentRange] of cases) {
    const response = await invoke(signedUrl(videoKey), { headers: { Range: range } }, env(videoBucket()));
    assert.equal(response.status, 206, range);
    assert.equal(await response.text(), expected, range);
    assert.equal(response.headers.get('content-range'), contentRange, range);
    assert.equal(response.headers.get('content-length'), String(expected.length), range);
  }
});

test('If-Range mismatch falls back to a complete 200 response', async () => {
  const response = await invoke(
    signedUrl(videoKey),
    { headers: { Range: 'bytes=2-5', 'If-Range': '"different"' } },
    env(videoBucket()),
  );
  assert.equal(response.status, 200);
  assert.equal((await response.arrayBuffer()).byteLength, videoBytes.length);
  assert.equal(response.headers.get('content-range'), null);
});

test('unsatisfied and multi-range requests return 416', async () => {
  for (const range of ['bytes=999-', 'bytes=0-1,4-5']) {
    const response = await invoke(signedUrl(videoKey), { headers: { Range: range } }, env(videoBucket()));
    assert.equal(response.status, 416, range);
    assert.equal(response.headers.get('content-range'), `bytes */${videoBytes.length}`);
  }
});

test('CORS preflight is answered without touching R2', async () => {
  const bucket = videoBucket();
  const response = await invoke(
    `https://${HOST}/v1/o/ignored`,
    {
      method: 'OPTIONS',
      headers: {
        Origin: 'https://go.eqmemory.cn',
        'Access-Control-Request-Method': 'GET',
        'Access-Control-Request-Headers': 'range, if-range',
      },
    },
    env(bucket),
  );
  assert.equal(response.status, 204);
  assert.equal(response.headers.get('access-control-allow-origin'), 'https://go.eqmemory.cn');
  assert.equal(bucket.calls.head + bucket.calls.get, 0);
});

test('download token returns attachment with signed UTF-8 filename', async () => {
  const response = await invoke(
    signedUrl(videoKey, { disposition: 'attachment', filename: '下载 "品牌" 视频.mp4' }),
    {},
    env(videoBucket()),
  );
  assert.equal(response.status, 200);
  assert.match(response.headers.get('content-disposition'), /^attachment;/);
  assert.match(response.headers.get('content-disposition'), /filename\*=UTF-8''/);
  assert.equal(response.headers.get('cache-control'), 'private, no-store');
});

test('unsafe inline content types are forced to attachment', async () => {
  const key = 'content/demo.svg';
  const bucket = new FakeR2Bucket({ [key]: { bytes: new TextEncoder().encode('<svg/>'), contentType: 'image/svg+xml' } });
  const response = await invoke(signedUrl(key, { disposition: 'inline', filename: 'demo.svg' }), {}, env(bucket));
  assert.match(response.headers.get('content-disposition'), /^attachment;/);
  assert.equal(response.headers.get('x-content-type-options'), 'nosniff');
});

test('invalid and tampered tokens are rejected before R2 access', async () => {
  const base = new URL(signedUrl(videoKey));
  const invalidUrls = [];

  const changedPath = new URL(base);
  changedPath.pathname += 'x';
  invalidUrls.push(changedPath);

  const changedSignature = new URL(base);
  const token = changedSignature.searchParams.get('token');
  changedSignature.searchParams.set('token', `${token.slice(0, -1)}${token.endsWith('A') ? 'B' : 'A'}`);
  invalidUrls.push(changedSignature);

  const extraQuery = new URL(base);
  extraQuery.searchParams.set('filename', 'forged.mp4');
  invalidUrls.push(extraQuery);

  const duplicateToken = `${base.toString()}&token=${encodeURIComponent(base.searchParams.get('token'))}`;
  invalidUrls.push(new URL(duplicateToken));

  const invalidClaims = [
    payloadFor(videoKey, { aud: 'other.example.com' }),
    payloadFor(videoKey, { disp: 'unknown' }),
    payloadFor(videoKey, { cap: 'write' }),
    payloadFor(videoKey, { exp: Math.floor(Date.now() / 1000) - 120 }),
    payloadFor(videoKey, { iat: Math.floor(Date.now() / 1000) + 120, exp: Math.floor(Date.now() / 1000) + 180 }),
    payloadFor(videoKey, { exp: Math.floor(Date.now() / 1000) + 7200 }),
  ];
  for (const payload of invalidClaims) {
    const url = new URL(`https://${HOST}${payload.path}`);
    url.searchParams.set('token', signPayload(payload));
    invalidUrls.push(url);
  }

  for (const url of invalidUrls) {
    const bucket = videoBucket();
    const response = await invoke(url, {}, env(bucket));
    assert.equal(response.status, 403, url.toString());
    assert.equal(bucket.calls.head + bucket.calls.get, 0, url.toString());
  }
});

test('missing objects and unsupported methods have stable errors', async () => {
  const missingKey = 'missing.bin';
  const missing = await invoke(signedUrl(missingKey), {}, env(new FakeR2Bucket()));
  assert.equal(missing.status, 404);

  const post = await invoke(signedUrl(videoKey), { method: 'POST' }, env(videoBucket()));
  assert.equal(post.status, 405);
  assert.equal(post.headers.get('allow'), 'GET, HEAD, OPTIONS');
});
