import { errorResponse, objectHeaders } from './headers.js';

const REQUEST_HEADERS = ['Range', 'If-Range', 'If-None-Match', 'If-Modified-Since', 'If-Match', 'If-Unmodified-Since'];
const RESPONSE_HEADERS = ['Content-Length', 'Content-Range', 'Content-Encoding', 'ETag', 'Last-Modified', 'Accept-Ranges'];

/**
 * Runs only after gateway authentication. The target must be a same-zone R2 custom
 * hostname protected by fail-closed Worker Routes, not a Worker Custom Domain.
 * Same-zone fetch reaches that hostname's native CDN/R2 origin without calling
 * its route Worker. The public hostname continues to require authentication.
 */
export async function nativeCachedRead(request, env, grant, origin) {
  const host = env.MEDIA_NATIVE_CACHE_HOST;
  if (!host || !/^[a-z0-9-]+(?:\.[a-z0-9-]+)+$/.test(host)
      || (host === new URL(request.url).host && env.MEDIA_NATIVE_CACHE_MODE !== 'route')) {
    return errorResponse(503, 'cache_configuration', origin);
  }
  if (request.headers.has('Range') && !/^bytes=(?:\d+-\d*|-\d+)$/.test(request.headers.get('Range'))) {
    return errorResponse(416, 'range', origin);
  }
  if (grant.key.split('/').some(part => !part || part === '.' || part === '..') || /[\\\x00-\x1f\x7f]/.test(grant.key)) {
    return errorResponse(403, 'scope', origin);
  }
  // Canonical resource key only: browser cookies, signatures, user identity and
  // no-cache headers never enter the native CDN cache key or upstream request.
  const url = new URL(`https://${host}`);
  url.pathname = '/' + grant.key.split('/').map(encodeURIComponent).join('/');
  const headers = new Headers({ Accept: '*/*', 'Accept-Encoding': 'identity' });
  for (const name of REQUEST_HEADERS) {
    const value = request.headers.get(name);
    if (value !== null) headers.set(name, value);
  }
  const upstream = await fetch(url, { method: request.method, headers, redirect: 'manual', signal: request.signal,
    cf: { cacheEverything: true } });
  if (![200, 206, 304, 404, 412, 416].includes(upstream.status)) {
    await upstream.body?.cancel();
    return errorResponse(502, 'media_upstream_unavailable', origin);
  }
  const output = objectHeaders({ contentType: upstream.headers.get('Content-Type') }, grant, origin);
  for (const name of RESPONSE_HEADERS) {
    const value = upstream.headers.get(name);
    if (value !== null) output.set(name, value);
  }
  output.set('X-Euframe-Delivery', 'native-cdn');
  output.set('X-Euframe-Cache', upstream.headers.get('CF-Cache-Status') || 'UNKNOWN');
  if (upstream.status >= 400) output.set('Cache-Control', 'no-store');
  const noBody = request.method === 'HEAD' || upstream.status === 304;
  if (noBody) await upstream.body?.cancel();
  return new Response(noBody ? null : upstream.body, { status: upstream.status, headers: output, encodeBody: 'manual' });
}
