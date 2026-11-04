/**
 * Edge copies of small objects (images, audio), keyed by object key. Use only AFTER a request has
 * passed every check: the key is shared by all viewers, and its synthetic URL has no public route.
 */
const CACHE_PATH = '/__edge-cache/v2/';
const EDGE_TTL_SECONDS = 86_400;
const DEFAULT_MAX_BYTES = 16 * 1024 * 1024;
const encoder = new TextEncoder();

export function edgeCache() {
  return globalThis.caches?.default ?? null;
}

export function cacheable(env, size) {
  const limit = Number(env.MEDIA_CACHE_MAX_BYTES || DEFAULT_MAX_BYTES);
  return Number.isSafeInteger(size) && size > 0 && Number.isSafeInteger(limit) && size <= limit;
}

export async function edgeCacheUrl(env, key) {
  const digest = new Uint8Array(await crypto.subtle.digest('SHA-256', encoder.encode(key)));
  const hex = [...digest].map((byte) => byte.toString(16).padStart(2, '0')).join('');
  return `https://${env.MEDIA_GATEWAY_AUDIENCE}${CACHE_PATH}${hex}`;
}

/** The cache answers Range with 206 and a matching If-None-Match with 304 by itself. */
export async function cachedObject(cache, cacheUrl, request) {
  if (!cache) return null;
  const headers = new Headers();
  for (const name of ['Range', 'If-None-Match']) {
    const value = request.headers.get(name);
    if (value) headers.set(name, value);
  }
  return (await cache.match(new Request(cacheUrl, { headers }))) ?? null;
}

export function storeObject(cache, cacheUrl, body, metadata) {
  const headers = new Headers({
    'Cache-Control': `public, max-age=${EDGE_TTL_SECONDS}`,
    'Content-Type': metadata.contentType || 'application/octet-stream',
    'Content-Length': String(metadata.size),
  });
  if (metadata.etag) headers.set('ETag', metadata.etag);
  if (metadata.lastModified) headers.set('Last-Modified', metadata.lastModified);
  return cache.put(new Request(cacheUrl), new Response(body, { headers }));
}
