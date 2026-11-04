import { errorResponse } from './headers.js';

/** One small admission before streaming. Preview traffic never calls a Durable Object. */
export async function consumeDownload(env, grant, origin) {
  if (!env.MEDIA_DOWNLOADS) return errorResponse(503, 'download_gate_unavailable', origin);
  try {
    const stub = env.MEDIA_DOWNLOADS.get(env.MEDIA_DOWNLOADS.idFromName(grant.downloadId));
    const response = await stub.fetch('https://download.internal/consume', {
      method: 'POST', body: JSON.stringify({ expires: grant.expires }),
    });
    if (response.status === 204) return null;
    return errorResponse(response.status === 409 ? 409 : 503,
      response.status === 409 ? 'download_used' : 'download_gate_unavailable', origin);
  } catch {
    return errorResponse(503, 'download_gate_unavailable', origin);
  }
}

/** A signed authorization allows one transfer; retries obtain a new authorization through the site's rate guard. */
export class MediaDownload {
  constructor(ctx) { this.ctx = ctx; }

  async fetch(request) {
    if (request.method !== 'POST' || new URL(request.url).pathname !== '/consume') return new Response(null, { status: 404 });
    const { expires } = await request.json();
    const now = Math.floor(Date.now() / 1000);
    if (!Number.isSafeInteger(expires) || expires <= now - 60 || expires > now + 86_460) return new Response(null, { status: 400 });
    return this.ctx.blockConcurrencyWhile(async () => {
      if (await this.ctx.storage.get('consumed')) return new Response(null, { status: 409 });
      await this.ctx.storage.put('consumed', true);
      // Retain the record beyond the verifier's full clock-skew allowance.
      await this.ctx.storage.setAlarm((expires + 120) * 1000);
      return new Response(null, { status: 204 });
    });
  }

  async alarm() { await this.ctx.storage.deleteAll(); }
}
