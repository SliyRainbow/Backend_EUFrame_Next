import assert from 'node:assert/strict';
import { afterEach, beforeEach, test } from 'node:test';
import worker from '../src/index.js';
import {
  FakeEdgeCache, FakeR2Bucket, SITE, embedded, navigated, signedUrl, testContext, testEnv,
} from './support.js';

const imageKey = 'uploads/2023/10/示例 图片.jpg';
const imageBytes = new TextEncoder().encode('0123456789abcdefghijklmnopqrstuvwxyz');

function bucket(extra = {}) {
  return new FakeR2Bucket({
    [imageKey]: { bytes: imageBytes, contentType: 'image/jpeg', metadata: { cacheControl: 'public, max-age=31536000' } },
    ...extra,
  });
}

let cache;
beforeEach(() => {
  cache = new FakeEdgeCache();
  globalThis.caches = { default: cache };
});
afterEach(() => {
  delete globalThis.caches;
});

async function invoke(url, headers = {}, { env = testEnv(bucket()), method = 'GET', ctx = testContext() } = {}) {
  const response = await worker.fetch(new Request(url, { method, headers }), env, ctx);
  return { response, ctx };
}

async function refusal(response) {
  assert.equal(response.headers.get('Cache-Control'), 'no-store');
  return (await response.json()).error;
}

test('a page of the site embeds the file for the browser it was issued to', async () => {
  const { response } = await invoke(signedUrl(imageKey), embedded());
  assert.equal(response.status, 200);
  assert.deepEqual(new Uint8Array(await response.arrayBuffer()), imageBytes);
  assert.equal(response.headers.get('Content-Type'), 'image/jpeg');
  assert.equal(response.headers.get('Content-Disposition'), 'inline');
  // Cached by the browser until the link expires (the test signer issues 30 minutes), never shared.
  const maxAge = Number(/^private, max-age=(\d+)$/.exec(response.headers.get('Cache-Control'))?.[1]);
  assert.ok(maxAge > 1790 && maxAge <= 1800, `max-age ${maxAge}`);
  assert.equal(response.headers.get('Cross-Origin-Resource-Policy'), 'same-site');
  assert.equal(response.headers.get('Content-Security-Policy'), "default-src 'none'; sandbox");
  assert.equal(response.headers.get('X-Content-Type-Options'), 'nosniff');
  assert.equal(response.headers.get('Access-Control-Allow-Origin'), null, 'no CORS without an Origin');
});

test('a copied link opened in a tab, pasted elsewhere or fetched by a tool is refused', async () => {
  const url = signedUrl(imageKey);
  const typedIntoAddressBar = { ...navigated(), 'Sec-Fetch-Site': 'none' };
  assert.equal(await refusal((await invoke(url, typedIntoAddressBar)).response), 'embedding');
  const openedFromThePage = navigated();
  assert.equal(await refusal((await invoke(url, openedFromThePage)).response), 'embedding');
  const otherSite = embedded('image', { 'Sec-Fetch-Site': 'cross-site' });
  assert.equal(await refusal((await invoke(url, otherSite)).response), 'embedding');
  const downloadTool = { Cookie: embedded().Cookie };
  assert.equal(await refusal((await invoke(url, downloadTool)).response), 'embedding');
  const frame = embedded('iframe');
  assert.equal(await refusal((await invoke(url, frame)).response), 'embedding');
});

test('the link works only with the session cookie it was bound to', async () => {
  const url = signedUrl(imageKey);
  const otherBrowser = embedded('image', { Cookie: `euframe_media=${'B'.repeat(43)}` });
  assert.equal(await refusal((await invoke(url, otherBrowser)).response), 'session');
  const noCookie = embedded('image', { Cookie: '' });
  assert.equal(await refusal((await invoke(url, noCookie)).response), 'session');
  const twoCookies = embedded('image', { Cookie: `${embedded().Cookie}; euframe_media=${'B'.repeat(43)}` });
  assert.equal(await refusal((await invoke(url, twoCookies)).response), 'session');
  const malformed = embedded('image', { Cookie: 'euframe_media=short' });
  assert.equal(await refusal((await invoke(url, malformed)).response), 'session');
});

test('browsers without Fetch Metadata pass only with the site as referrer', async () => {
  const url = signedUrl(imageKey);
  const cookie = embedded().Cookie;
  assert.equal((await invoke(url, { Cookie: cookie, Referer: `${SITE}/` })).response.status, 200);
  assert.equal(await refusal((await invoke(url, { Cookie: cookie, Referer: 'https://elsewhere.example/' })).response), 'embedding');
});

test('a download link is followed from the site and saved under its own name', async () => {
  const url = signedUrl(imageKey, { filename: '示例 图片.jpg' });
  const { response } = await invoke(url, navigated());
  assert.equal(response.status, 200);
  assert.equal(response.headers.get('Content-Disposition'),
    'attachment; filename="__ __.jpg"; filename*=UTF-8\'\'%E7%A4%BA%E4%BE%8B%20%E5%9B%BE%E7%89%87.jpg');
  assert.equal(response.headers.get('Cache-Control'), 'private, no-store');
  assert.equal(await refusal((await invoke(url, embedded())).response), 'embedding', 'not as an embedded resource');
  assert.equal(await refusal((await invoke(url, { ...navigated(), 'Sec-Fetch-Site': 'none' })).response), 'embedding');
  // the site's local /media proxy forwards the navigation with Sec-Fetch-Mode rewritten to cors
  assert.equal((await invoke(url, { ...navigated(), 'Sec-Fetch-Mode': 'cors' })).response.status, 200);
});

test('tampered, expired and out-of-scope links are refused', async () => {
  const tampered = new URL(signedUrl(imageKey));
  tampered.searchParams.set('e', String(Number(tampered.searchParams.get('e')) + 1));
  assert.equal(await refusal((await invoke(tampered, embedded())).response), 'token');
  const expired = signedUrl(imageKey, { expires: Math.floor(Date.now() / 1000) - 120 });
  assert.equal(await refusal((await invoke(expired, embedded())).response), 'expired');
  const outsidePrefix = signedUrl('backups/site.sql');
  assert.equal(await refusal((await invoke(outsidePrefix, embedded())).response), 'scope');
});

test('new S3 uploads are delivered only when the content prefix is explicitly enabled', async () => {
  const key = 'content/42/2026/10/18/upload.png';
  const env = testEnv(bucket({ [key]: { bytes: imageBytes, contentType: 'image/png' } }), {
    MEDIA_KEY_PREFIXES: 'uploads/,content/',
  });
  const response = (await invoke(signedUrl(key), embedded(), { env })).response;
  assert.equal(response.status, 200);
  assert.deepEqual(new Uint8Array(await response.arrayBuffer()), imageBytes);
  assert.equal(await refusal((await invoke(signedUrl(key), embedded())).response), 'scope');
  assert.equal(await refusal((await invoke(signedUrl('content-backup/private.bin'), embedded(), { env })).response), 'scope');
});

test('Range, If-Range, conditional and HEAD requests follow RFC 9110', async () => {
  const env = testEnv(bucket(), { MEDIA_CACHE_MAX_BYTES: '1' });
  const url = signedUrl(imageKey);
  const partial = (await invoke(url, embedded('video', { Range: 'bytes=10-14' }), { env })).response;
  assert.equal(partial.status, 206);
  assert.equal(partial.headers.get('Content-Range'), 'bytes 10-14/36');
  assert.equal(await partial.text(), 'abcde');
  const unsatisfiable = (await invoke(url, embedded('video', { Range: 'bytes=99-' }), { env })).response;
  assert.equal(unsatisfiable.status, 416);
  assert.equal(unsatisfiable.headers.get('Content-Range'), 'bytes */36');
  const staleIfRange = (await invoke(url, embedded('video', { Range: 'bytes=0-1', 'If-Range': '"other"' }), { env })).response;
  assert.equal(staleIfRange.status, 200);
  const notModified = (await invoke(url, embedded('image', { 'If-None-Match': '"etag-1"' }), { env })).response;
  assert.equal(notModified.status, 304);
  const head = (await invoke(url, embedded(), { env, method: 'HEAD' })).response;
  assert.equal(head.status, 200);
  assert.equal(head.headers.get('Content-Length'), '36');
  assert.equal(await head.text(), '');
});

test('metadata stored with the old uploads never reaches the browser; markup is never inline', async () => {
  const htmlKey = 'uploads/2023/10/page.html';
  const env = testEnv(bucket({ [htmlKey]: { bytes: new TextEncoder().encode('<script>1</script>'), contentType: 'text/html' } }));
  const image = (await invoke(signedUrl(imageKey), embedded(), { env })).response;
  assert.doesNotMatch(image.headers.get('Cache-Control'), /31536000/);
  const html = (await invoke(signedUrl(htmlKey), embedded(), { env })).response;
  assert.equal(html.status, 403, 'unsafe preview cannot bypass the download grant');
  assert.equal(html.headers.get('Content-Security-Policy'), "default-src 'none'; sandbox");
});

test('fetch() from an allowed site origin gets credentialed CORS; other origins are refused', async () => {
  const url = signedUrl(imageKey);
  const allowed = (await invoke(url, embedded('empty', { Origin: SITE, 'Sec-Fetch-Mode': 'cors' }))).response;
  assert.equal(allowed.status, 200);
  assert.equal(allowed.headers.get('Access-Control-Allow-Origin'), SITE);
  assert.equal(allowed.headers.get('Access-Control-Allow-Credentials'), 'true');
  assert.match(allowed.headers.get('Vary'), /Origin/);
  const other = (await invoke(url, embedded('empty', { Origin: 'https://elsewhere.example' }))).response;
  assert.equal(await refusal(other), 'origin');
  const preflight = (await invoke(url, { Origin: SITE, 'Access-Control-Request-Method': 'GET', 'Access-Control-Request-Headers': 'range' }, { method: 'OPTIONS' })).response;
  assert.equal(preflight.status, 204);
  assert.equal(preflight.headers.get('Access-Control-Allow-Credentials'), 'true');
  const badPreflight = (await invoke(url, { Origin: SITE, 'Access-Control-Request-Method': 'GET', 'Access-Control-Request-Headers': 'authorization' }, { method: 'OPTIONS' })).response;
  assert.equal(badPreflight.status, 403);
});

test('small objects are cached at the edge after authorization and served from there', async () => {
  const env = testEnv(bucket(), { MEDIA_CACHE_MAX_BYTES: '1024' });
  const first = await invoke(signedUrl(imageKey), embedded(), { env });
  await first.response.arrayBuffer();
  await first.ctx.settle();
  assert.equal(cache.calls.put, 1);

  const reads = env.MEDIA_BUCKET.calls.get;
  const second = (await invoke(signedUrl(imageKey), embedded(), { env })).response;
  assert.equal(second.status, 200);
  assert.deepEqual(new Uint8Array(await second.arrayBuffer()), imageBytes);
  assert.equal(env.MEDIA_BUCKET.calls.get, reads, 'served without reading R2');
  assert.equal(second.headers.get('Content-Disposition'), 'inline');
  assert.match(second.headers.get('Cache-Control'), /^private, max-age=/);

  const ranged = (await invoke(signedUrl(imageKey), embedded('audio', { Range: 'bytes=0-3' }), { env })).response;
  assert.equal(ranged.status, 206);
  assert.equal(await ranged.text(), '0123');
});

test('refused requests never touch the edge cache; large objects are not cached', async () => {
  await invoke(signedUrl(imageKey), { ...navigated(), 'Sec-Fetch-Site': 'none' });
  assert.equal(cache.calls.match, 0);

  const env = testEnv(bucket(), { MEDIA_CACHE_MAX_BYTES: '10' });
  const { response, ctx } = await invoke(signedUrl(imageKey), embedded(), { env });
  await response.arrayBuffer();
  await ctx.settle();
  assert.equal(cache.calls.put, 0);
});

test('a Range miss on a small object keeps a whole copy for the next viewer', async () => {
  const env = testEnv(bucket(), { MEDIA_CACHE_MAX_BYTES: '1024' });
  const { response, ctx } = await invoke(signedUrl(imageKey), embedded('audio', { Range: 'bytes=0-3' }), { env });
  assert.equal(response.status, 206);
  await response.arrayBuffer();
  await ctx.settle();
  assert.equal(cache.calls.put, 1);
});

test('only GET, HEAD and OPTIONS are served', async () => {
  const { response } = await invoke(signedUrl(imageKey), embedded(), { method: 'POST' });
  assert.equal(response.status, 405);
});
