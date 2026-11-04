import assert from 'node:assert/strict';
import test from 'node:test';
import worker from '../src/index.js';
import { FakeR2Bucket, embedded, navigated, signedUrl, testContext, testEnv } from './support.js';

const key = 'uploads/file.zip';
const envFor = overrides => testEnv(new FakeR2Bucket({ [key]: {
  bytes: new TextEncoder().encode('a complete file'), contentType: 'application/zip',
} }), overrides);
const invoke = (url, env, headers = navigated(), method = 'GET') => worker.fetch(new Request(url, { headers, method }), env, testContext());

test('only one of twenty concurrent replays may start transferring the same download', async () => {
  const env = envFor();
  const url = signedUrl(key, { filename: 'file.zip' });
  const responses = await Promise.all(Array.from({ length: 20 }, () => invoke(url, env)));
  assert.equal(responses.filter(r => r.status === 200).length, 1);
  assert.equal(responses.filter(r => r.status === 409).length, 19);
  for (const response of responses) await response.arrayBuffer();
});

test('legacy attachment signatures remain usable once during a coordinated backend upgrade', async () => {
  const env = envFor({ MEDIA_REQUIRE_DOWNLOAD_NONCE: 'false' });
  const url = signedUrl(key, { filename: 'file.zip', nonce: null });
  const first = await invoke(url, env);
  assert.equal(first.status, 200);
  await first.arrayBuffer();
  assert.equal((await invoke(url, env)).status, 409);
});

test('HEAD and missing objects do not consume a grant; a fresh nonce permits a new authorized download', async () => {
  const env = envFor();
  const url = signedUrl(key, { filename: 'file.zip' });
  assert.equal((await invoke(url, env, navigated(), 'HEAD')).status, 200);
  assert.equal(env.MEDIA_DOWNLOADS.calls, 0);
  assert.equal((await invoke(signedUrl('uploads/missing.zip', { filename: 'missing.zip' }), env)).status, 404);
  assert.equal(env.MEDIA_DOWNLOADS.calls, 0);
  const first = await invoke(url, env);
  assert.equal(first.status, 200);
  await first.arrayBuffer();
  assert.equal((await invoke(url, env)).status, 409);
  const next = await invoke(signedUrl(key, { filename: 'file.zip', nonce: 'AQECAwQFBgcICQoLDA0ODw' }), env);
  assert.equal(next.status, 200);
  await next.arrayBuffer();
});

test('preview does not enter the download gate and failures in the gate fail closed', async () => {
  const env = envFor({ MEDIA_DOWNLOADS: undefined });
  const preview = await invoke(signedUrl(key), env, embedded());
  assert.equal(preview.status, 403);
  assert.equal((await preview.json()).error, 'download_required');
  const download = await invoke(signedUrl(key, { filename: 'file.zip' }), env);
  assert.equal(download.status, 503);
  assert.equal((await download.json()).error, 'download_gate_unavailable');
});

test('a ranged transfer also consumes the grant and cannot be replayed for the rest of the file', async () => {
  const env = envFor();
  const url = signedUrl(key, { filename: 'file.zip' });
  const part = await invoke(url, env, navigated({ Range: 'bytes=0-3' }));
  assert.equal(part.status, 206);
  assert.equal(await part.text(), 'a co');
  assert.equal((await invoke(url, env, navigated({ Range: 'bytes=4-' }))).status, 409);
});
