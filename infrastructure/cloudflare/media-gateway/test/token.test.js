import assert from 'node:assert/strict';
import test from 'node:test';
import { MediaTokenError, base64UrlDecode, sessionBinding, verifyMediaToken } from '../src/token.js';
import { SESSION, signedUrl, testEnv } from './support.js';

// Shared with WorkerGatewaySignerTest on the backend: same secret (bytes 1..32), key, expiry and session.
const VECTOR_NOW = 1767225000;
const VECTOR_INLINE = 'https://file.eqmemory.cn/v2/o/dXBsb2Fkcy8yMDIzLzEwL-ekuuS-iyDlm77niYcuanBn'
  + '?e=1767225600&b=NeeRJJ3aM8cReaxOkX4cMl4ST_AIQfY5Ci6_msSfkpg&k=k1&s=BFsE1frgafzDI9DPu_VUzvDFK6DgzSaw26-AL-_-fxQ';
const VECTOR_ATTACHMENT = 'https://file.eqmemory.cn/v2/o/dXBsb2Fkcy8yMDIzLzEwL-ekuuS-iyDlm77niYcuanBn'
  + '?e=1767225600&b=NeeRJJ3aM8cReaxOkX4cMl4ST_AIQfY5Ci6_msSfkpg&k=k1&d=1&n=56S65L6LIOWbvueJhy5qcGc'
  + '&s=9ZmJPL6bzXdDCLQR61a0PcuUqDsPv0BwUc5fN6kOYY0';

test('the shared vector verifies and names the object it grants', async () => {
  assert.equal(await sessionBinding(SESSION), 'NeeRJJ3aM8cReaxOkX4cMl4ST_AIQfY5Ci6_msSfkpg');
  const inline = await verifyMediaToken(new URL(VECTOR_INLINE), testEnv(), VECTOR_NOW);
  assert.deepEqual(inline, {
    key: 'uploads/2023/10/示例 图片.jpg',
    expires: 1767225600,
    binding: 'NeeRJJ3aM8cReaxOkX4cMl4ST_AIQfY5Ci6_msSfkpg',
    disposition: 'inline',
    filename: null,
    downloadId: null,
  });
  const attachment = await verifyMediaToken(new URL(VECTOR_ATTACHMENT), testEnv(), VECTOR_NOW);
  assert.equal(attachment.disposition, 'attachment');
  assert.equal(attachment.filename, '示例 图片.jpg');
});

test('download nonces are signed and mandatory after the backend rollout', async () => {
  const env = testEnv(undefined, { MEDIA_REQUIRE_DOWNLOAD_NONCE: 'true' });
  const url = new URL(signedUrl('uploads/file.zip', { filename: 'file.zip' }));
  assert.ok((await verifyMediaToken(url, env)).downloadId);
  url.searchParams.set('j', 'AQECAwQFBgcICQoLDA0ODw');
  await assert.rejects(verifyMediaToken(url, env), /invalid signature/);
  await rejects(VECTOR_ATTACHMENT, 'download nonce required', env);
});

test('the v3 download vector matches WorkerGatewaySignerTest in Java', async () => {
  const url = VECTOR_ATTACHMENT.replace('&s=9ZmJPL6bzXdDCLQR61a0PcuUqDsPv0BwUc5fN6kOYY0',
    '&j=AAECAwQFBgcICQoLDA0ODw&s=cdJ0lVUTlB6_50AUTwpGpP-e-V2qZSQhKB9EMwQRB_8');
  const grant = await verifyMediaToken(new URL(url), testEnv(undefined, { MEDIA_REQUIRE_DOWNLOAD_NONCE: 'true' }), VECTOR_NOW);
  assert.equal(grant.disposition, 'attachment');
  assert.equal(grant.filename, '示例 图片.jpg');
});

async function rejects(url, reason, env = testEnv(), now = VECTOR_NOW) {
  await assert.rejects(verifyMediaToken(new URL(url), env, now), (error) => {
    assert.ok(error instanceof MediaTokenError, `expected MediaTokenError, got ${error}`);
    assert.equal(error.message, reason);
    return true;
  });
}

test('any change to a signed field breaks the signature', async () => {
  const url = new URL(VECTOR_INLINE);
  url.searchParams.set('e', '1767225601');
  await rejects(url, 'invalid signature');
  const otherBinding = new URL(VECTOR_INLINE);
  otherBinding.searchParams.set('b', 'A'.repeat(43));
  await rejects(otherBinding, 'invalid signature');
  const otherKey = VECTOR_INLINE.replace('dXBsb2Fkcy8yMDIzLzEwL-ekuuS-iyDlm77niYcuanBn', 'dXBsb2Fkcy8yMDIzLzEwL290aGVyLmpwZw');
  await rejects(otherKey, 'invalid signature');
  // Turning an inline link into a download is a different signed statement.
  const asDownload = new URL(VECTOR_INLINE);
  asDownload.searchParams.set('d', '1');
  asDownload.searchParams.set('n', '56S65L6LIOWbvueJhy5qcGc');
  await rejects(asDownload, 'invalid signature');
});

test('malformed links are refused before any signature work', async () => {
  await rejects(VECTOR_INLINE.replace('/v2/o/', '/v1/o/'), 'invalid path');
  await rejects(`${VECTOR_INLINE}&x=1`, 'invalid query');
  await rejects(`${VECTOR_INLINE}&e=1767225600`, 'duplicate query parameter');
  await rejects(VECTOR_INLINE.replace('&k=k1', ''), 'invalid query');
  await rejects(VECTOR_INLINE.replace('&k=k1', '&k=k%201'), 'invalid key id');
  await rejects(VECTOR_ATTACHMENT.replace('&d=1', '&d=2'), 'invalid disposition');
  assert.throws(() => base64UrlDecode('dXBsb2Fkcw='), MediaTokenError);
  assert.throws(() => base64UrlDecode('dXBsb2Fkcx'), MediaTokenError, 'non-canonical trailing bits');
});

test('expired links and links that outlive the configured lifetime are refused', async () => {
  await rejects(VECTOR_INLINE, 'expired', testEnv(), 1767225600 + 61);
  await rejects(VECTOR_INLINE, 'lifetime exceeded', testEnv(undefined, { MEDIA_INLINE_MAX_TTL_SECONDS: '300' }));
  await rejects(VECTOR_ATTACHMENT, 'lifetime exceeded', testEnv(undefined, { MEDIA_DOWNLOAD_MAX_TTL_SECONDS: '300' }));
});

test('links for another host or key are refused; the previous key works during rotation', async () => {
  await rejects(VECTOR_INLINE.replace('file.eqmemory.cn', 'files.eqmemory.cn'), 'invalid audience');
  await rejects(VECTOR_INLINE, 'unknown key', testEnv(undefined, { MEDIA_GATEWAY_TOKEN_KID: 'k2' }));
  const rotated = testEnv(undefined, {
    MEDIA_GATEWAY_TOKEN_KID: 'k2',
    MEDIA_GATEWAY_TOKEN_SECRET: Buffer.alloc(32, 9).toString('base64'),
    MEDIA_GATEWAY_PREVIOUS_TOKEN_KID: 'k1',
    MEDIA_GATEWAY_PREVIOUS_TOKEN_SECRET: testEnv().MEDIA_GATEWAY_TOKEN_SECRET,
  });
  assert.equal((await verifyMediaToken(new URL(VECTOR_INLINE), rotated, VECTOR_NOW)).key, 'uploads/2023/10/示例 图片.jpg');
});

test('a link signed with the test signer verifies at the current time', async () => {
  const grant = await verifyMediaToken(new URL(signedUrl('uploads/a.png')), testEnv());
  assert.equal(grant.key, 'uploads/a.png');
});

test('an additional gateway host requires its own signed audience and explicit configuration', async () => {
  const host = 'cdn.example.test';
  const preview = new URL(signedUrl('uploads/a.png', { host }));
  await assert.rejects(verifyMediaToken(preview, testEnv()), /invalid audience/);
  const env = testEnv(undefined, { MEDIA_GATEWAY_ALTERNATE_AUDIENCES: host });
  assert.equal((await verifyMediaToken(preview, env)).key, 'uploads/a.png');
  const renamed = new URL(signedUrl('uploads/a.png'));
  renamed.host = host;
  await assert.rejects(verifyMediaToken(renamed, env), /invalid signature/);
  assert.equal((await verifyMediaToken(new URL(signedUrl('uploads/a.png')), env)).key, 'uploads/a.png');
  const attachment = new URL(signedUrl('uploads/a.png', { host, filename: 'a.png' }));
  assert.equal((await verifyMediaToken(attachment, env)).disposition, 'attachment');
  const unconfigured = new URL(signedUrl('uploads/a.png', { host: 'unconfigured.example.test' }));
  await assert.rejects(verifyMediaToken(unconfigured, env), /invalid audience/);
  await assert.rejects(verifyMediaToken(preview, { ...env, MEDIA_GATEWAY_AUDIENCE: '' }), /invalid audience/);
});
