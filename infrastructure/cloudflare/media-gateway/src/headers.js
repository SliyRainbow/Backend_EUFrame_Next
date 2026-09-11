const INLINE_TYPES = new Set([
  'image/jpeg', 'image/png', 'image/gif', 'image/webp', 'image/avif',
  'video/mp4', 'video/webm', 'video/ogg', 'video/quicktime',
  'audio/mpeg', 'audio/mp4', 'audio/flac', 'audio/ogg', 'audio/wav', 'audio/x-wav', 'audio/aac',
  'application/pdf',
]);
const EXPOSE_HEADERS = 'ETag, Content-Length, Content-Range, Accept-Ranges, Content-Disposition';

export function allowedOrigins(env) {
  return new Set(String(env.MEDIA_ALLOWED_ORIGINS || '').split(',').map((value) => value.trim()).filter(Boolean));
}

export function requestOrigin(request, env) {
  const origin = request.headers.get('Origin');
  if (!origin) return null;
  return allowedOrigins(env).has(origin) ? origin : false;
}

export function applyCors(headers, origin) {
  if (!origin) return;
  headers.set('Access-Control-Allow-Origin', origin);
  headers.set('Access-Control-Expose-Headers', EXPOSE_HEADERS);
  headers.append('Vary', 'Origin');
}

export function preflightResponse(request, env) {
  const origin = requestOrigin(request, env);
  if (origin === false || !origin) return new Response(null, { status: 403, headers: { 'Cache-Control': 'no-store' } });
  const method = request.headers.get('Access-Control-Request-Method') || '';
  if (method !== 'GET' && method !== 'HEAD') return new Response(null, { status: 405, headers: { Allow: 'GET, HEAD, OPTIONS' } });
  const requested = (request.headers.get('Access-Control-Request-Headers') || '')
    .split(',').map((value) => value.trim().toLowerCase()).filter(Boolean);
  const allowed = new Set(['range', 'if-range', 'if-none-match']);
  if (requested.some((header) => !allowed.has(header))) return new Response(null, { status: 403 });
  const headers = new Headers({
    'Access-Control-Allow-Origin': origin,
    'Access-Control-Allow-Methods': 'GET, HEAD, OPTIONS',
    'Access-Control-Allow-Headers': 'Range, If-Range, If-None-Match',
    'Access-Control-Max-Age': '3600',
    'Cache-Control': 'private, max-age=3600',
    Vary: 'Origin',
  });
  return new Response(null, { status: 204, headers });
}

function cleanFilename(filename) {
  const base = String(filename || 'download').replace(/\\/g, '/').split('/').pop()
    .replace(/[\x00-\x1f\x7f]/g, '').trim();
  return (base || 'download').slice(0, 240);
}

function asciiFilename(filename) {
  return (filename.normalize('NFKD').replace(/[^\x20-\x7e]/g, '_')
    .replace(/["\\;]/g, '_').replace(/\s+/g, ' ').trim() || 'download').slice(0, 120);
}

function rfc5987(value) {
  return encodeURIComponent(value).replace(/['()*]/g, (char) => `%${char.charCodeAt(0).toString(16).toUpperCase()}`);
}

export function contentDisposition(payload, contentType) {
  const filename = cleanFilename(payload.filename);
  const disposition = payload.disp === 'inline' && INLINE_TYPES.has(String(contentType).toLowerCase())
    ? 'inline' : 'attachment';
  return `${disposition}; filename="${asciiFilename(filename)}"; filename*=UTF-8''${rfc5987(filename)}`;
}

export function objectHeaders(object, payload, origin, { length, range } = {}) {
  const headers = new Headers();
  object.writeHttpMetadata(headers);
  const contentType = headers.get('Content-Type') || 'application/octet-stream';
  headers.set('Content-Type', contentType);
  headers.set('ETag', object.httpEtag);
  headers.set('Accept-Ranges', 'bytes');
  headers.set('Content-Length', String(length ?? object.size));
  if (range) headers.set('Content-Range', `bytes ${range.start}-${range.end}/${object.size}`);
  else headers.delete('Content-Range');
  headers.set('Content-Disposition', contentDisposition(payload, contentType));
  headers.set('X-Content-Type-Options', 'nosniff');
  headers.set('Referrer-Policy', 'no-referrer');
  const remaining = Math.max(payload.exp - Math.floor(Date.now() / 1000), 0);
  headers.set('Cache-Control', payload.disp === 'attachment'
    ? 'private, no-store'
    : `private, max-age=${Math.min(remaining, 60)}, must-revalidate`);
  applyCors(headers, origin);
  return headers;
}
