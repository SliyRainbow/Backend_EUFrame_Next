/** 返回已显式启用且与请求匹配的 localhost 开发来源；未启用或来源无效时返回 null。 */
export function allowedDevelopmentOrigin(request, env) {
  if (env.MEDIA_DEVELOPMENT_ENABLED !== 'true') return null;

  const origin = env.MEDIA_DEVELOPMENT_ORIGIN;
  try {
    const configured = new URL(origin);
    if (configured.protocol !== 'http:' || configured.hostname !== 'localhost' || configured.origin !== origin) return null;
  } catch {
    return null;
  }

  const requestOrigin = request.headers.get('Origin');
  const referer = request.headers.get('Referer');
  if (requestOrigin !== null && requestOrigin !== origin) return null;
  if (referer !== null) {
    try {
      const source = new URL(referer);
      if (source.origin !== origin || source.username || source.password) return null;
    } catch {
      return null;
    }
  }
  return requestOrigin !== null || referer !== null ? origin : null;
}
