import assert from 'node:assert/strict';
import test from 'node:test';
import worker from '../src/index.js';
import { embedded, navigated, signedUrl, testContext, testEnv } from './support.js';

test('authenticated users share canonical native CDN bytes without sharing credentials or outer responses', async t => {
  const calls = [];
  t.mock.method(globalThis, 'fetch', async (url, options) => {
    calls.push({ url: String(url), options });
    return new Response('cached bytes', { headers: { 'Content-Type': 'image/jpeg', 'Content-Length': '12',
      'CF-Cache-Status': 'HIT', 'Set-Cookie': 'unsafe=1', 'Cache-Control': 'public, max-age=999999' } });
  });
  const env = testEnv(undefined, { MEDIA_NATIVE_CACHE_HOST: 'cdn.eqmemory.cn' });
  for (const session of [undefined, 'B'.repeat(43)]) {
    const url = signedUrl('uploads/示例 image.jpg', { session });
    const headers = embedded('image', { ...(session ? { Cookie: `euframe_media=${session}` } : {}), 'Cache-Control': 'no-cache' });
    const response = await worker.fetch(new Request(url, { headers }), env, testContext());
    assert.equal(response.status, 200);
    assert.equal(await response.text(), 'cached bytes');
    assert.match(response.headers.get('Cache-Control'), /^private, max-age=/);
    assert.equal(response.headers.get('Set-Cookie'), null);
    assert.equal(response.headers.get('X-Euframe-Cache'), 'HIT');
  }
  assert.equal(calls[0].url, calls[1].url);
  assert.equal(calls[0].url, 'https://cdn.eqmemory.cn/uploads/%E7%A4%BA%E4%BE%8B%20image.jpg');
  for (const { options } of calls) {
    for (const name of ['Cookie', 'Authorization', 'Origin', 'Referer', 'Cache-Control']) assert.equal(options.headers.get(name), null);
    assert.equal(options.headers.get('Accept-Encoding'), 'identity');
    assert.equal(options.cf.cacheEverything, true);
  }
  assert.equal(env.MEDIA_DOWNLOADS.calls, 0);
});

test('unauthorized, out-of-scope and malformed ranges never reach the native CDN', async t => {
  let calls = 0;
  t.mock.method(globalThis, 'fetch', async () => { calls++; return new Response('unexpected'); });
  const env = testEnv(undefined, { MEDIA_NATIVE_CACHE_HOST: 'cdn.eqmemory.cn' });
  for (const [url, headers, status] of [
    [signedUrl('uploads/a.jpg'), {}, 403],
    [signedUrl('uploads/a.jpg'), navigated(), 403],
    [signedUrl('backups/a.jpg'), embedded(), 403],
    [signedUrl('uploads/../a.jpg'), embedded(), 403],
    [signedUrl('uploads/a.jpg'), embedded('video', { Range: 'bytes=0-1,3-4' }), 416],
  ]) assert.equal((await worker.fetch(new Request(url, { headers }), env, testContext())).status, status);
  assert.equal(calls, 0);
});

test('native responses stream with Range headers and download admission still runs on cache hits', async t => {
  t.mock.method(globalThis, 'fetch', async (_url, options) => {
    assert.equal(options.headers.get('Range'), 'bytes=0-3');
    return new Response('0123', { status: 206, headers: { 'Content-Type': 'application/zip', 'Content-Length': '4',
      'Content-Range': 'bytes 0-3/12', 'CF-Cache-Status': 'HIT' } });
  });
  const env = testEnv(undefined, { MEDIA_NATIVE_CACHE_HOST: 'cdn.eqmemory.cn' });
  const url = signedUrl('uploads/a.zip', { filename: 'a.zip' });
  const request = () => new Request(url, { headers: navigated({ Range: 'bytes=0-3' }) });
  const first = await worker.fetch(request(), env, testContext());
  assert.equal(first.status, 206);
  assert.equal(first.headers.get('Content-Range'), 'bytes 0-3/12');
  assert.equal(first.headers.get('Cache-Control'), 'private, no-store');
  assert.equal(await first.text(), '0123');
  assert.equal((await worker.fetch(request(), env, testContext())).status, 409);
});

test('a protected R2 route can use the same hostname as its canonical cache origin', async t => {
  const host = 'cdn.example.test';
  let calls = 0;
  t.mock.method(globalThis, 'fetch', async url => {
    calls++;
    assert.equal(String(url), `https://${host}/uploads/a.jpg`);
    return new Response('image', { headers: { 'Content-Type': 'image/jpeg', 'Content-Length': '5' } });
  });
  const env = testEnv(undefined, { MEDIA_GATEWAY_AUDIENCE: host, MEDIA_NATIVE_CACHE_HOST: host });
  const request = () => new Request(signedUrl('uploads/a.jpg', { host }), { headers: embedded() });
  assert.equal((await worker.fetch(request(), env, testContext())).status, 503);
  assert.equal(calls, 0, 'same-host custom domains must not recurse');
  env.MEDIA_NATIVE_CACHE_MODE = 'route';
  const response = await worker.fetch(request(), env, testContext());
  assert.equal(response.status, 200);
  assert.equal(await response.text(), 'image');
  assert.equal(calls, 1);
  const alternate = testEnv(undefined, { MEDIA_GATEWAY_ALTERNATE_AUDIENCES: host, MEDIA_NATIVE_CACHE_HOST: host });
  assert.equal((await worker.fetch(request(), alternate, testContext())).status, 503);
  assert.equal(calls, 1, 'alternate hostnames require the same explicit route configuration');
});
