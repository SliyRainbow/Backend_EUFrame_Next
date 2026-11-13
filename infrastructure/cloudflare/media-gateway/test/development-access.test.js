import assert from 'node:assert/strict';
import { test } from 'node:test';
import worker from '../src/index.js';
import { allowedDevelopmentOrigin } from '../src/development-access.js';
import { FakeEdgeCache, FakeR2Bucket, HOST, SITE, embedded, signedUrl, testContext, testEnv } from './support.js';

const origin = 'http://localhost:3600';
const clientIp = '203.0.113.10';
const imageKey = 'uploads/development/example.png';
const archiveKey = 'uploads/development/example.zip';
const bytes = new TextEncoder().encode('0123456789');

function developmentEnv(overrides = {}) {
  return testEnv(new FakeR2Bucket({
    [imageKey]: { bytes, contentType: 'image/png' },
    [archiveKey]: { bytes, contentType: 'application/zip' },
  }), {
    MEDIA_DEVELOPMENT_ORIGIN: origin,
    MEDIA_DEVELOPMENT_ENABLED: 'true',
    ...overrides,
  });
}

function headers(extra = {}) {
  return { 'CF-Connecting-IP': clientIp, Referer: `${origin}/video`,
    'Sec-Fetch-Site': 'cross-site', 'Sec-Fetch-Dest': 'image', ...extra };
}

function request(extraHeaders = {}) {
  return new Request(`https://${HOST}/v2/o/example`, { headers: headers(extraHeaders) });
}

async function invoke(env, { url = signedUrl(imageKey), extraHeaders = {}, method = 'GET', ctx = testContext() } = {}) {
  return worker.fetch(new Request(url, { method, headers: headers(extraHeaders) }), env, ctx);
}

test('development access stays enabled until its operator explicitly disables it', (t) => {
  const env = developmentEnv();
  t.mock.timers.enable({ apis: ['Date'], now: Date.UTC(2026, 10, 13) });
  assert.equal(allowedDevelopmentOrigin(request(), env), origin);
  t.mock.timers.tick(365 * 86_400_000);
  assert.equal(allowedDevelopmentOrigin(request(), env), origin);
  env.MEDIA_DEVELOPMENT_ENABLED = 'false';
  assert.equal(allowedDevelopmentOrigin(request(), env), null);
});

test('missing, invalid or non-local configuration cannot enable the exception', () => {
  const invalid = [
    { MEDIA_DEVELOPMENT_ORIGIN: '' },
    { MEDIA_DEVELOPMENT_ENABLED: undefined },
    { MEDIA_DEVELOPMENT_ENABLED: '' },
    { MEDIA_DEVELOPMENT_ENABLED: 'false' },
    { MEDIA_DEVELOPMENT_ENABLED: 'TRUE' },
    { MEDIA_DEVELOPMENT_ENABLED: true },
    { MEDIA_DEVELOPMENT_ORIGIN: `${origin}/` },
    { MEDIA_DEVELOPMENT_ORIGIN: 'http://localhost:3600.example.com' },
    { MEDIA_DEVELOPMENT_ORIGIN: SITE },
  ];
  assert.equal(allowedDevelopmentOrigin(request(), testEnv()), null);
  for (const override of invalid) {
    assert.equal(allowedDevelopmentOrigin(request(), developmentEnv(override)), null, JSON.stringify(override));
  }
});

test('changing the developer network does not invalidate a signed local preview', async () => {
  const env = developmentEnv();
  const url = signedUrl(imageKey);
  for (const ip of ['203.0.113.10', '203.0.113.11', '2001:db8::a']) {
    const response = await invoke(env, { url, extraHeaders: { 'CF-Connecting-IP': ip } });
    assert.equal(response.status, 200);
    assert.equal(await response.text(), '0123456789');
  }
});

test('Origin and Referer must identify the exact localhost origin and cannot conflict', () => {
  const env = developmentEnv();
  assert.equal(allowedDevelopmentOrigin(request(), env), origin);
  assert.equal(allowedDevelopmentOrigin(request({ Origin: origin }), env), origin);
  const originOnly = request({ Origin: origin });
  originOnly.headers.delete('Referer');
  assert.equal(allowedDevelopmentOrigin(originOnly, env), origin);
  const withoutSource = request();
  withoutSource.headers.delete('Referer');
  assert.equal(allowedDevelopmentOrigin(withoutSource, env), null);
  for (const extra of [
    { Origin: 'null' }, { Origin: '' }, { Origin: 'http://localhost:3601' },
    { Origin: 'https://elsewhere.example' }, { Origin: `${origin}/` },
    { Referer: 'http://localhost:3600.example.com/' },
    { Referer: 'http://localhost:3600@elsewhere.example/' },
    { Referer: 'http://user@localhost:3600/' },
    { Referer: 'http://127.0.0.1:3600/' },
    { Origin: origin, Referer: `${SITE}/` },
    { Origin: origin, Referer: 'invalid' },
  ]) {
    assert.equal(allowedDevelopmentOrigin(request(extra), env), null, JSON.stringify(extra));
  }
});

test('authorized local media works without its original cookie and is never browser-cacheable', async () => {
  const env = developmentEnv();
  for (const destination of ['image', 'video', 'audio', 'track', 'empty']) {
    const response = await invoke(env, { extraHeaders: { Origin: origin, 'Sec-Fetch-Dest': destination } });
    assert.equal(response.status, 200, destination);
    assert.equal(await response.text(), '0123456789');
    assert.equal(response.headers.get('Access-Control-Allow-Origin'), origin);
    assert.equal(response.headers.get('Access-Control-Allow-Credentials'), 'true');
    assert.equal(response.headers.get('Cross-Origin-Resource-Policy'), 'cross-origin');
    assert.equal(response.headers.get('Cache-Control'), 'private, no-store');
    assert.equal(response.headers.get('Content-Security-Policy'), "default-src 'none'; sandbox");
  }
  const withoutOrigin = await invoke(env);
  assert.equal(withoutOrigin.status, 200);
  assert.equal(withoutOrigin.headers.get('Access-Control-Allow-Origin'), null);
  await withoutOrigin.arrayBuffer();
});

test('disabled or mismatched exceptions refuse cookie-free requests before storage access', async () => {
  const cases = [
    { env: developmentEnv({ MEDIA_DEVELOPMENT_ORIGIN: '' }) },
    { env: developmentEnv({ MEDIA_DEVELOPMENT_ENABLED: 'false' }) },
    { env: developmentEnv(), extraHeaders: { Referer: 'http://localhost:3601/' } },
    { env: developmentEnv(), extraHeaders: { Origin: 'null' } },
    { env: developmentEnv(), extraHeaders: { Referer: 'https://elsewhere.example/' } },
  ];
  for (const { env, extraHeaders } of cases) {
    const response = await invoke(env, { extraHeaders });
    assert.equal(response.status, 403);
    assert.equal(response.headers.get('Cross-Origin-Resource-Policy'), 'same-site');
    assert.deepEqual(env.MEDIA_BUCKET.calls, { head: 0, get: 0 });
    assert.equal(env.MEDIA_DOWNLOADS.calls, 0);
  }
});

test('development access retains signatures, audience, link expiry, scope and query validation', async () => {
  const env = developmentEnv();
  const changedBinding = new URL(signedUrl(imageKey));
  changedBinding.searchParams.set('b', 'B'.repeat(43));
  const addedParameter = new URL(signedUrl(imageKey));
  addedParameter.searchParams.set('development', 'true');
  const expired = signedUrl(imageKey, { expires: Math.floor(Date.now() / 1000) - 120 });
  for (const [url, reason] of [
    [`https://${HOST}/${imageKey}`, 'token'],
    [`https://${HOST}/v2/o/${Buffer.from(imageKey).toString('base64url')}`, 'token'],
    [changedBinding, 'token'], [addedParameter, 'token'],
    [signedUrl(imageKey, { secret: Buffer.alloc(32, 0) }), 'token'],
    [signedUrl(imageKey, { host: 'elsewhere.example' }), 'token'],
    [expired, 'expired'], [signedUrl('backups/private.sql'), 'scope'],
  ]) {
    const response = await invoke(env, { url });
    assert.equal(response.status, 403);
    assert.equal((await response.json()).error, reason);
  }
  assert.deepEqual(env.MEDIA_BUCKET.calls, { head: 0, get: 0 });
  assert.equal(env.MEDIA_DOWNLOADS.calls, 0);
});

test('direct navigation, script embedding and mismatched download destinations remain forbidden', async () => {
  const env = developmentEnv();
  for (const extraHeaders of [
    { 'Sec-Fetch-Site': 'none' }, { 'Sec-Fetch-Dest': 'document' },
    { 'Sec-Fetch-Dest': 'iframe' }, { 'Sec-Fetch-Dest': 'script' },
  ]) {
    const response = await invoke(env, { extraHeaders });
    assert.equal(response.status, 403);
    assert.equal((await response.json()).error, 'embedding');
  }
  const attachmentAsImage = await invoke(env, { url: signedUrl(archiveKey, { filename: 'example.zip' }) });
  assert.equal(attachmentAsImage.status, 403);
  assert.deepEqual(env.MEDIA_BUCKET.calls, { head: 0, get: 0 });
  assert.equal(env.MEDIA_DOWNLOADS.calls, 0);
});

test('local previews keep Range, conditional requests and HEAD semantics', async () => {
  const env = developmentEnv();
  const partial = await invoke(env, { extraHeaders: { Origin: origin, 'Sec-Fetch-Dest': 'video', Range: 'bytes=2-5' } });
  assert.equal(partial.status, 206);
  assert.equal(await partial.text(), '2345');
  assert.equal(partial.headers.get('Content-Range'), 'bytes 2-5/10');
  assert.equal(partial.headers.get('Cache-Control'), 'private, no-store');
  const head = await invoke(env, { method: 'HEAD' });
  assert.equal(head.status, 200);
  assert.equal(head.headers.get('Content-Length'), '10');
  assert.equal(head.headers.get('Cross-Origin-Resource-Policy'), 'cross-origin');
  assert.equal(await head.text(), '');
  const unchanged = await invoke(env, { extraHeaders: { 'If-None-Match': '"etag-1"' } });
  assert.equal(unchanged.status, 304);
  assert.equal(unchanged.headers.get('Cache-Control'), 'private, no-store');
  const invalidRange = await invoke(env, { extraHeaders: { Range: 'bytes=99-' } });
  assert.equal(invalidRange.status, 416);
});

test('local preflights allow only the existing media methods and headers without caching the exception', async () => {
  const env = developmentEnv();
  const extraHeaders = { Origin: origin, 'Access-Control-Request-Method': 'GET', 'Access-Control-Request-Headers': 'range,if-range' };
  const allowed = await invoke(env, { method: 'OPTIONS', extraHeaders });
  assert.equal(allowed.status, 204);
  assert.equal(allowed.headers.get('Access-Control-Allow-Origin'), origin);
  assert.equal(allowed.headers.get('Access-Control-Max-Age'), '0');
  assert.equal((await invoke(env, { method: 'OPTIONS', extraHeaders: { ...extraHeaders,
    'Access-Control-Request-Headers': 'authorization' } })).status, 403);
  assert.equal((await invoke(env, { method: 'OPTIONS', extraHeaders: { ...extraHeaders,
    'Access-Control-Request-Method': 'PUT' } })).status, 405);
  assert.equal((await invoke(env, { method: 'POST' })).status, 405);
  assert.deepEqual(env.MEDIA_BUCKET.calls, { head: 0, get: 0 });
});

test('local downloads still require attachment grants and consume each authorization once', async () => {
  const env = developmentEnv();
  const preview = await invoke(env, { url: signedUrl(archiveKey) });
  assert.equal(preview.status, 403);
  assert.equal((await preview.json()).error, 'download_required');
  const url = signedUrl(archiveKey, { filename: 'example.zip' });
  const extraHeaders = { 'Sec-Fetch-Dest': 'document', 'Sec-Fetch-Mode': 'navigate' };
  assert.equal((await invoke(env, { url, extraHeaders, method: 'HEAD' })).status, 200);
  assert.equal(env.MEDIA_DOWNLOADS.calls, 0);
  const first = await invoke(env, { url, extraHeaders: { ...extraHeaders, Range: 'bytes=0-3' } });
  assert.equal(first.status, 206);
  assert.equal(await first.text(), '0123');
  const replay = await invoke(env, { url, extraHeaders });
  assert.equal(replay.status, 409);
  assert.equal((await replay.json()).error, 'download_used');
  const missingGate = await invoke(developmentEnv({ MEDIA_DOWNLOADS: undefined }), { url, extraHeaders });
  assert.equal(missingGate.status, 503);
});

test('production visitors keep the existing session requirement and response policy', async () => {
  const env = developmentEnv();
  const url = signedUrl(imageKey);
  const siteHeaders = embedded('image', { Referer: `${SITE}/`, Origin: SITE, 'CF-Connecting-IP': clientIp });
  const production = await worker.fetch(new Request(url, { headers: siteHeaders }), env, testContext());
  assert.equal(production.status, 200);
  assert.equal(production.headers.get('Cross-Origin-Resource-Policy'), 'same-site');
  assert.match(production.headers.get('Cache-Control'), /^private, max-age=/);
  assert.equal(production.headers.get('Access-Control-Allow-Origin'), SITE);
  await production.arrayBuffer();
  const noCookie = await worker.fetch(new Request(url, { headers: { ...siteHeaders, Cookie: '' } }), env, testContext());
  assert.equal(noCookie.status, 403);
  assert.equal((await noCookie.json()).error, 'session');
});

test('disabling development access refuses cached objects before a cache lookup', async (t) => {
  const previousCaches = globalThis.caches;
  const cache = new FakeEdgeCache();
  globalThis.caches = { default: cache };
  t.after(() => { if (previousCaches === undefined) delete globalThis.caches; else globalThis.caches = previousCaches; });
  const env = developmentEnv();
  const url = signedUrl(imageKey);
  const ctx = testContext();
  await (await invoke(env, { url, ctx })).arrayBuffer();
  await ctx.settle();
  assert.equal(cache.calls.put, 1);
  const cached = await invoke(env, { url });
  assert.equal(cached.headers.get('Cache-Control'), 'private, no-store');
  assert.equal(await cached.text(), '0123456789');
  const reads = cache.calls.match;
  env.MEDIA_DEVELOPMENT_ENABLED = 'false';
  assert.equal((await invoke(env, { url })).status, 403);
  assert.equal(cache.calls.match, reads);
});

test('native CDN delivery keeps its shared cache isolated from development credentials', async (t) => {
  const env = developmentEnv({ MEDIA_NATIVE_CACHE_HOST: HOST, MEDIA_NATIVE_CACHE_MODE: 'route' });
  const upstream = t.mock.method(globalThis, 'fetch', async (url, options) => {
    assert.equal(url.pathname, `/${imageKey}`);
    assert.equal(url.search, '');
    for (const name of ['Cookie', 'Origin', 'Referer', 'CF-Connecting-IP']) assert.equal(options.headers.has(name), false);
    return new Response(bytes, { headers: { 'Content-Type': 'image/png', 'CF-Cache-Status': 'HIT', 'Content-Length': '10' } });
  });
  const response = await invoke(env);
  assert.equal(response.status, 200);
  assert.equal(response.headers.get('X-Euframe-Delivery'), 'native-cdn');
  assert.equal(response.headers.get('Cache-Control'), 'private, no-store');
  assert.equal(response.headers.get('Cross-Origin-Resource-Policy'), 'cross-origin');
  assert.equal(await response.text(), '0123456789');
  assert.equal((await invoke(env, { extraHeaders: { Referer: 'http://localhost:3601/' } })).status, 403);
  assert.equal(upstream.mock.callCount(), 1);
});
