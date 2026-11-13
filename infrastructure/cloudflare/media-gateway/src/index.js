/**
 * @preserve
 * localhost 开发访问：MEDIA_DEVELOPMENT_ENABLED="true" 时持续生效，不自动到期。
 * MEDIA_DEVELOPMENT_ORIGIN 指定精确来源，当前为 http://localhost:3600。
 * 仅豁免匹配请求的媒体 Cookie 绑定与 same-site 嵌入限制；签名、资源范围及下载核销仍须通过。
 * Origin/Referer 可被非浏览器客户端伪造，本例外不用于识别具体开发者。
 * 结束开发时将线上 MEDIA_DEVELOPMENT_ENABLED 改为 "false" 并保存部署；同步修改 wrangler.toml，
 * 再移除媒体 WAF 规则中的 localhost 例外。关闭开关即可立即恢复 Worker 的常规校验。
 */
import { MediaTokenError, sessionBinding, verifyMediaToken } from './token.js';
import { allowedOrigins, embeddingAllowed, sameValue, sessionCookie } from './policy.js';
import { errorResponse, objectHeaders, preflightResponse } from './headers.js';
import { MediaRangeError, parseMediaRange, shouldHonorRange } from './range.js';
import { cacheable, cachedObject, edgeCache, edgeCacheUrl, storeObject } from './cache.js';
import { nativeCachedRead } from './native-cache.js';
import { consumeDownload } from './downloads.js';
import { allowedDevelopmentOrigin } from './development-access.js';
export { MediaDownload } from './downloads.js';

const MAX_URL_LENGTH = 4096;

function keyAllowed(env, key) {
  return String(env.MEDIA_KEY_PREFIXES || '').split(',').map((value) => value.trim())
    .some((prefix) => prefix.endsWith('/') && key.startsWith(prefix));
}

function metadataOf(object) {
  return {
    contentType: object.httpMetadata?.contentType,
    etag: object.httpEtag,
    lastModified: object.uploaded?.toUTCString(),
    size: object.size,
  };
}

function notModified(object, request) {
  const value = request.headers.get('If-None-Match');
  if (!value) return false;
  return value.split(',').map((item) => item.trim().replace(/^W\//, '')).some((item) => item === '*' || item === object.httpEtag);
}

function notModifiedResponse(object, grant, origin) {
  const headers = objectHeaders(metadataOf(object), grant, origin);
  return new Response(null, { status: 304, headers });
}

async function rangeObject(bucket, key, firstHead, range) {
  let head = firstHead;
  let selected = range;
  for (let attempt = 0; attempt < 2; attempt++) {
    const object = await bucket.get(key, {
      range: { offset: selected.start, length: selected.length },
      onlyIf: { etagMatches: head.etag },
    });
    if (object == null) return null;
    if ('body' in object && object.body) return { object, range: selected };
    // The object changed between HEAD and GET: re-read its size and serve the same bytes range.
    head = await bucket.head(key);
    if (!head) return null;
    selected = parseMediaRange(`bytes=${selected.start}-${selected.end}`, head.size);
  }
  return null;
}

function fromCache(cached, grant, origin) {
  const headers = objectHeaders({
    contentType: cached.headers.get('Content-Type'),
    etag: cached.headers.get('ETag'),
    lastModified: cached.headers.get('Last-Modified'),
  }, grant, origin);
  for (const name of ['Content-Length', 'Content-Range']) {
    const value = cached.headers.get(name);
    if (value) headers.set(name, value);
  }
  return new Response(cached.status === 304 ? null : cached.body, { status: cached.status, headers });
}

async function serve(request, env, ctx, grant, origin) {
  const bucket = env.MEDIA_BUCKET;
  if (request.method === 'HEAD') {
    const head = await bucket.head(grant.key);
    if (!head) return errorResponse(404, 'not_found', origin);
    if (notModified(head, request)) return notModifiedResponse(head, grant, origin);
    return new Response(null, { status: 200, headers: objectHeaders(metadataOf(head), grant, origin, { length: head.size }) });
  }

  const cache = edgeCache();
  const cacheUrl = cache ? await edgeCacheUrl(env, grant.key) : null;
  const hit = await cachedObject(cache, cacheUrl, request);
  if (hit) return fromCache(hit, grant, origin);

  let requestedRange = request.headers.get('Range');
  let head;
  if (requestedRange || request.headers.has('If-None-Match')) {
    head = await bucket.head(grant.key);
    if (!head) return errorResponse(404, 'not_found', origin);
    if (notModified(head, request)) return notModifiedResponse(head, grant, origin);
    if (requestedRange && !shouldHonorRange(request.headers.get('If-Range'), head.httpEtag)) requestedRange = null;
  }

  if (requestedRange) {
    let range;
    try {
      range = parseMediaRange(requestedRange, head.size);
    } catch (error) {
      if (error instanceof MediaRangeError) {
        return errorResponse(416, 'range', origin, { 'Content-Range': `bytes */${head.size}`, 'Accept-Ranges': 'bytes' });
      }
      throw error;
    }
    const selected = await rangeObject(bucket, grant.key, head, range);
    if (!selected) return errorResponse(404, 'not_found', origin);
    // Media players start with a Range request; keep a whole copy for the next viewer.
    if (cache && cacheable(env, selected.object.size)) {
      ctx?.waitUntil(bucket.get(grant.key).then((whole) => (
        whole?.body ? storeObject(cache, cacheUrl, whole.body, metadataOf(whole)) : undefined
      )).catch(() => {}));
    }
    return new Response(selected.object.body, {
      status: 206,
      headers: objectHeaders(metadataOf(selected.object), grant, origin, { length: selected.range.length, range: selected.range }),
    });
  }

  const object = await bucket.get(grant.key);
  if (!object || !('body' in object) || !object.body) return errorResponse(404, 'not_found', origin);
  let body = object.body;
  if (cache && cacheable(env, object.size)) {
    const [client, copy] = body.tee();
    body = client;
    ctx?.waitUntil(storeObject(cache, cacheUrl, copy, metadataOf(object)).catch(() => {}));
  }
  return new Response(body, { status: 200, headers: objectHeaders(metadataOf(object), grant, origin, { length: object.size }) });
}

export default {
  async fetch(request, env, ctx) {
    const origins = allowedOrigins(env);
    const developmentOrigin = allowedDevelopmentOrigin(request, env);
    if (developmentOrigin) origins.add(developmentOrigin);
    const origin = request.headers.get('Origin');
    if (origin && !origins.has(origin)) return errorResponse(403, 'origin', null);
    if (request.method === 'OPTIONS') {
      const response = origin ? preflightResponse(request, origin) : errorResponse(403, 'origin', null);
      if (developmentOrigin && response.status === 204) response.headers.set('Access-Control-Max-Age', '0');
      return response;
    }
    if (request.method !== 'GET' && request.method !== 'HEAD') {
      return errorResponse(405, 'method', origin, { Allow: 'GET, HEAD, OPTIONS' });
    }
    if (request.url.length > MAX_URL_LENGTH) return errorResponse(414, 'url', origin);

    let grant;
    try {
      grant = await verifyMediaToken(new URL(request.url), env);
    } catch (error) {
      if (error instanceof MediaTokenError) return errorResponse(403, error.message === 'expired' ? 'expired' : 'token', origin);
      return errorResponse(500, null, origin);
    }
    if (!keyAllowed(env, grant.key)) return errorResponse(403, 'scope', origin);
    if (!developmentOrigin) {
      const session = sessionCookie(request, env.MEDIA_SESSION_COOKIE || 'euframe_media');
      if (!session || !sameValue(await sessionBinding(session), grant.binding)) return errorResponse(403, 'session', origin);
    }
    if (!embeddingAllowed(request, origins, grant.disposition, { allowCrossSite: developmentOrigin != null })) {
      return errorResponse(403, 'embedding', origin);
    }

    try {
      const response = env.MEDIA_NATIVE_CACHE_HOST
        ? await nativeCachedRead(request, env, grant, origin)
        : await serve(request, env, ctx, grant, origin);
      // An archive must not become an unmetered download through a preview grant.
      if (grant.disposition === 'inline' && [200, 206].includes(response.status)
          && response.headers.get('Content-Disposition') !== 'inline') {
        await response.body?.cancel();
        return errorResponse(403, 'download_required', origin);
      }
      if (grant.disposition === 'attachment' && request.method === 'GET' && [200, 206].includes(response.status)) {
        const refusal = await consumeDownload(env, grant, origin);
        if (refusal) {
          await response.body?.cancel();
          return refusal;
        }
      }
      if (developmentOrigin) {
        response.headers.set('Cross-Origin-Resource-Policy', 'cross-origin');
        response.headers.set('Cache-Control', 'private, no-store');
      }
      return response;
    } catch {
      return errorResponse(500, null, origin);
    }
  },
};
