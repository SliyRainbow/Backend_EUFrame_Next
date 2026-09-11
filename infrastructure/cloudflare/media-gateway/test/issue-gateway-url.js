import { createHmac } from 'node:crypto';

const VERSION = 'v1';

function base64url(value) {
  return Buffer.from(value).toString('base64url');
}

export function issueGatewayUrl(key, options = {}) {
  const baseUrl = process.env.MEDIA_GATEWAY_BASE_URL;
  const audience = process.env.MEDIA_GATEWAY_AUDIENCE;
  const kid = process.env.MEDIA_GATEWAY_TOKEN_KID || 'v1';
  const secret = Buffer.from(process.env.MEDIA_GATEWAY_TOKEN_SECRET || '', 'base64');
  if (!baseUrl || !audience || secret.length < 32) throw new Error('media gateway is not configured');

  const path = `/v1/o/${base64url(Buffer.from(key, 'utf8'))}`;
  const now = Math.floor(Date.now() / 1000);
  const disposition = options.disposition === 'attachment' ? 'attachment' : 'inline';
  const ttl = Number(options.ttlSeconds || (disposition === 'attachment' ? 300 : 3600));
  const payload = {
    aud: audience,
    path,
    key,
    cap: 'read',
    disp: disposition,
    filename: options.filename || 'download',
    iat: now,
    exp: now + ttl,
  };
  const payloadPart = Buffer.from(JSON.stringify(payload), 'utf8').toString('base64url');
  const input = `${VERSION}.${kid}.${payloadPart}`;
  const signature = createHmac('sha256', secret).update(input, 'ascii').digest('base64url');
  const token = `${input}.${signature}`;
  return { url: `${baseUrl}${path}?token=${encodeURIComponent(token)}`, expiresAt: payload.exp };
}
