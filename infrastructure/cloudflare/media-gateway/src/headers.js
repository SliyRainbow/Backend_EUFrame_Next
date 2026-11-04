const INLINE_TYPES = new Set([
  'image/jpeg', 'image/png', 'image/gif', 'image/webp', 'image/avif',
  'video/mp4', 'video/webm', 'video/ogg', 'video/quicktime',
  'audio/mpeg', 'audio/mp4', 'audio/flac', 'audio/ogg', 'audio/wav', 'audio/x-wav', 'audio/aac',
  'text/vtt', 'application/x-subrip', 'text/plain',
]);
const EXPOSE_HEADERS = 'ETag, Content-Length, Content-Range, Accept-Ranges, Content-Disposition';
const MAX_BROWSER_CACHE_SECONDS = 3600;

/** Credentialed CORS for site pages that fetch() a file (subtitles, lyrics); null origin = no CORS. */
export function applyCors(headers, origin) {
  if (!origin) return;
  headers.set('Access-Control-Allow-Origin', origin);
  headers.set('Access-Control-Allow-Credentials', 'true');
  headers.set('Access-Control-Expose-Headers', EXPOSE_HEADERS);
  headers.append('Vary', 'Origin');
}

function baseHeaders() {
  return new Headers({
    'X-Content-Type-Options': 'nosniff',
    'Referrer-Policy': 'no-referrer',
    // Responses are bytes, never documents: nothing in them may run or load.
    'Content-Security-Policy': "default-src 'none'; sandbox",
    'Cross-Origin-Resource-Policy': 'same-site',
  });
}

export function errorResponse(status, reason, origin, extraHeaders = {}) {
  const headers = baseHeaders();
  headers.set('Cache-Control', 'no-store');
  headers.set('Content-Type', 'application/json');
  for (const [name, value] of Object.entries(extraHeaders)) headers.set(name, value);
  applyCors(headers, origin);
  return new Response(reason ? JSON.stringify({ error: reason }) : null, { status, headers });
}

export function preflightResponse(request, origin) {
  const method = request.headers.get('Access-Control-Request-Method') || '';
  if (method !== 'GET' && method !== 'HEAD') return errorResponse(405, 'method', null, { Allow: 'GET, HEAD, OPTIONS' });
  const requested = (request.headers.get('Access-Control-Request-Headers') || '')
    .split(',').map((value) => value.trim().toLowerCase()).filter(Boolean);
  const allowed = new Set(['range', 'if-range', 'if-none-match']);
  if (requested.some((header) => !allowed.has(header))) return errorResponse(403, 'headers', null);
  const headers = new Headers({
    'Access-Control-Allow-Methods': 'GET, HEAD, OPTIONS',
    'Access-Control-Allow-Headers': 'Range, If-Range, If-None-Match',
    'Access-Control-Max-Age': '3600',
    'Cache-Control': 'no-store',
  });
  applyCors(headers, origin);
  return new Response(null, { status: 204, headers });
}

function asciiFilename(filename) {
  return (filename.normalize('NFKD').replace(/[^\x20-\x7e]/g, '_')
    .replace(/["\\;]/g, '_').replace(/\s+/g, ' ').trim() || 'download').slice(0, 120);
}

function rfc5987(value) {
  return encodeURIComponent(value).replace(/['()*]/g, (char) => `%${char.charCodeAt(0).toString(16).toUpperCase()}`);
}

export function contentDisposition(grant, contentType) {
  if (grant.disposition === 'inline' && INLINE_TYPES.has(contentType)) return 'inline';
  const filename = String(grant.filename || grant.key.split('/').pop() || 'download')
    .replace(/[\x00-\x1f\x7f]/g, '').trim() || 'download';
  return `attachment; filename="${asciiFilename(filename)}"; filename*=UTF-8''${rfc5987(filename)}`;
}

/**
 * Headers for an object served to the browser that holds the link. Metadata stored on the object
 * (Cache-Control, Content-Disposition from the old site's uploads) never reaches the browser.
 */
export function objectHeaders(metadata, grant, origin, { length, range, now = Math.floor(Date.now() / 1000) } = {}) {
  const headers = baseHeaders();
  const contentType = (metadata.contentType || 'application/octet-stream').split(';')[0].trim().toLowerCase();
  headers.set('Content-Type', metadata.contentType || 'application/octet-stream');
  headers.set('Content-Disposition', contentDisposition(grant, contentType));
  if (metadata.etag) headers.set('ETag', metadata.etag);
  if (metadata.lastModified) headers.set('Last-Modified', metadata.lastModified);
  headers.set('Accept-Ranges', 'bytes');
  if (length != null) headers.set('Content-Length', String(length));
  if (range) headers.set('Content-Range', `bytes ${range.start}-${range.end}/${metadata.size}`);
  headers.set('Cache-Control', grant.disposition === 'attachment'
    ? 'private, no-store'
    : `private, max-age=${Math.max(0, Math.min(grant.expires - now, MAX_BROWSER_CACHE_SECONDS))}`);
  // A cached copy must not answer the same link opened directly as a page.
  headers.append('Vary', 'Sec-Fetch-Dest');
  applyCors(headers, origin);
  return headers;
}
