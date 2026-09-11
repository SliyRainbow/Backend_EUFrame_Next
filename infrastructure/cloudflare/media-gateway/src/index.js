import { verifyMediaToken, MediaTokenError } from './token.js';
import { parseMediaRange, shouldHonorRange, MediaRangeError } from './range.js';
import { applyCors, objectHeaders, preflightResponse, requestOrigin } from './headers.js';

function errorResponse(status, origin, extraHeaders = {}) {
  const headers = new Headers({
    'Cache-Control': 'private, no-store',
    'Referrer-Policy': 'no-referrer',
    'X-Content-Type-Options': 'nosniff',
    ...extraHeaders,
  });
  applyCors(headers, origin);
  return new Response(null, { status, headers });
}

function singleToken(url) {
  const entries = [...url.searchParams.entries()];
  if (entries.length !== 1 || entries[0][0] !== 'token') throw new MediaTokenError('invalid query');
  return entries[0][1];
}

function notModified(object, request) {
  const value = request.headers.get('If-None-Match');
  if (!value) return false;
  return value.split(',').map((item) => item.trim()).some((item) => item === '*' || item === object.httpEtag);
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
    head = await bucket.head(key);
    if (!head) return null;
    selected = parseMediaRange(`bytes=${selected.start}-${selected.end}`, head.size);
  }
  return null;
}

export default {
  async fetch(request, env) {
    const url = new URL(request.url);
    if (request.method === 'OPTIONS') return preflightResponse(request, env);
    if (request.method !== 'GET' && request.method !== 'HEAD') {
      return errorResponse(405, null, { Allow: 'GET, HEAD, OPTIONS' });
    }
    const origin = requestOrigin(request, env);
    if (origin === false) return errorResponse(403, null);
    if (url.toString().length > 16_384 || !/^\/v1\/o\/[A-Za-z0-9_-]+$/.test(url.pathname)) {
      return errorResponse(403, origin);
    }

    let payload;
    try {
      payload = await verifyMediaToken(singleToken(url), url, env);
    } catch (error) {
      if (error instanceof MediaTokenError) return errorResponse(403, origin);
      return errorResponse(500, origin);
    }

    try {
      if (request.method === 'HEAD') {
        const object = await env.MEDIA_BUCKET.head(payload.key);
        if (!object) return errorResponse(404, origin);
        if (notModified(object, request)) return errorResponse(304, origin, { ETag: object.httpEtag });
        return new Response(null, { status: 200, headers: objectHeaders(object, payload, origin) });
      }

      let requestedRange = request.headers.get('Range');
      let head;
      if (requestedRange || request.headers.has('If-None-Match')) {
        head = await env.MEDIA_BUCKET.head(payload.key);
        if (!head) return errorResponse(404, origin);
        if (notModified(head, request)) return errorResponse(304, origin, { ETag: head.httpEtag });
        if (requestedRange && !shouldHonorRange(request.headers.get('If-Range'), head.httpEtag)) {
          requestedRange = null;
        }
      }

      if (requestedRange) {
        let range;
        try {
          range = parseMediaRange(requestedRange, head.size);
        } catch (error) {
          if (error instanceof MediaRangeError) {
            return errorResponse(416, origin, {
              'Content-Range': `bytes */${head.size}`,
              'Accept-Ranges': 'bytes',
            });
          }
          throw error;
        }
        const selected = await rangeObject(env.MEDIA_BUCKET, payload.key, head, range);
        if (!selected) return errorResponse(404, origin);
        return new Response(selected.object.body, {
          status: 206,
          headers: objectHeaders(selected.object, payload, origin, {
            length: selected.range.length,
            range: selected.range,
          }),
        });
      }

      const object = await env.MEDIA_BUCKET.get(payload.key);
      if (!object || !('body' in object) || !object.body) return errorResponse(404, origin);
      return new Response(object.body, { status: 200, headers: objectHeaders(object, payload, origin) });
    } catch {
      return errorResponse(500, origin);
    }
  },
};
