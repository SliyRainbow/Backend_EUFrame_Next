/**
 * Who may use a valid link. A link is bound to one browser session (its cookie) and may only be
 * used the way the site uses it: embedded by a page of the site, or, for downloads, navigated to
 * from it. Typing or pasting the link, other sites, and tools without browser metadata are refused.
 *
 * Sec-Fetch-Site and Sec-Fetch-Dest distinguish embedded media from attachment navigation.
 * Sec-Fetch-Mode is not used as an identity check. "document" denotes top-level navigation.
 */
const SAME_SITE = new Set(['same-origin', 'same-site']);
const EMBED_DESTINATIONS = new Set(['image', 'video', 'audio', 'track', 'empty']);
const SESSION_VALUE = /^[A-Za-z0-9_-]{43}$/;

export function allowedOrigins(env) {
  return new Set(String(env.MEDIA_ALLOWED_ORIGINS || '').split(',').map((value) => value.trim()).filter(Boolean));
}

/** Origin of the page behind the request: the Origin header, else the origin part of the Referer. */
export function requestOrigin(request) {
  const origin = request.headers.get('Origin');
  if (origin && origin !== 'null') return origin;
  const referer = request.headers.get('Referer');
  if (!referer) return null;
  try {
    return new URL(referer).origin;
  } catch {
    return null;
  }
}

/** The session cookie value, or null unless exactly one well-formed value is present. */
export function sessionCookie(request, name) {
  const prefix = `${name}=`;
  const values = (request.headers.get('Cookie') || '').split(';')
    .map((part) => part.trim())
    .filter((part) => part.startsWith(prefix))
    .map((part) => part.slice(prefix.length));
  return values.length === 1 && SESSION_VALUE.test(values[0]) ? values[0] : null;
}

export function sameValue(left, right) {
  if (typeof left !== 'string' || typeof right !== 'string' || left.length !== right.length) return false;
  let difference = 0;
  for (let index = 0; index < left.length; index++) difference |= left.charCodeAt(index) ^ right.charCodeAt(index);
  return difference === 0;
}

export function embeddingAllowed(request, origins, disposition, { allowCrossSite = false } = {}) {
  const site = request.headers.get('Sec-Fetch-Site');
  if (site == null) {
    // Browsers without Fetch Metadata still say which page asked; tools usually say nothing.
    const origin = requestOrigin(request);
    return origin != null && origins.has(origin);
  }
  if (!SAME_SITE.has(site) && !(allowCrossSite && site === 'cross-site')) return false;
  const destination = request.headers.get('Sec-Fetch-Dest');
  if (disposition === 'attachment') return destination === 'document';
  return EMBED_DESTINATIONS.has(destination);
}
