// sramadah ai — free AI proxy for the app.
// The Anthropic key lives only here (as the ANTHROPIC_API_KEY secret), never in the app.
// Every request is counted per device, per IP and in total for the day, so the bill stays capped.

const MAX_PROMPT = 14000;
const SYSTEM =
  'أنت «مساعدك الذكي» (sramadah ai) داخل تطبيق مواعيد وعادات وأوقات صلاة. ' +
  'ساعد المستخدم في تنظيم يومه وعاداته وأجب عن أسئلته بإيجاز، والتزم بالصيغة المطلوبة في رسالته.';

const today = () => new Date().toISOString().slice(0, 10);

export class Limits {
  constructor(state) {
    this.storage = state.storage;
  }

  // One instance for the whole app: requests are handled one at a time, so the counts are exact.
  async fetch(request) {
    const { device, ip, perDevice, perIp, total } = await request.json();
    const day = today();
    if ((await this.storage.get('day')) !== day) {
      await this.storage.deleteAll();
      await this.storage.put('day', day);
    }
    const keys = ['d:' + device, 'i:' + ip, 't'];
    const got = await this.storage.get(keys);
    const d = got.get(keys[0]) || 0, i = got.get(keys[1]) || 0, t = got.get(keys[2]) || 0;
    if (d >= perDevice || i >= perIp) return Response.json({ ok: false, reason: 'device', left: 0 });
    if (t >= total) return Response.json({ ok: false, reason: 'total', left: 0 });
    await this.storage.put({ [keys[0]]: d + 1, [keys[1]]: i + 1, t: t + 1 });
    return Response.json({ ok: true, left: perDevice - d - 1 });
  }
}

function cors(request, env) {
  const origin = request.headers.get('Origin') || '';
  const allowed = (env.ALLOWED_ORIGINS || '').split(',').map((s) => s.trim());
  return {
    'Access-Control-Allow-Origin': allowed.includes(origin) ? origin : allowed[0] || '*',
    'Access-Control-Allow-Methods': 'POST, OPTIONS',
    'Access-Control-Allow-Headers': 'content-type',
    'Access-Control-Max-Age': '86400',
    Vary: 'Origin',
  };
}

export default {
  async fetch(request, env) {
    const headers = cors(request, env);
    const reply = (body, status = 200) => Response.json(body, { status, headers });

    if (request.method === 'OPTIONS') return new Response(null, { status: 204, headers });
    const url = new URL(request.url);
    if (request.method === 'GET' && url.pathname === '/') return reply({ ok: true, service: 'sramadah ai' });
    if (request.method !== 'POST' || url.pathname !== '/chat') return reply({ error: 'not_found' }, 404);
    if (!env.ANTHROPIC_API_KEY) return reply({ error: 'not_configured' }, 503);

    let body;
    try { body = await request.json(); } catch { return reply({ error: 'bad_request' }, 400); }
    const prompt = typeof body.prompt === 'string' ? body.prompt : '';
    const device = typeof body.device === 'string' ? body.device.slice(0, 64) : '';
    if (!prompt || prompt.length > MAX_PROMPT || device.length < 8) return reply({ error: 'bad_request' }, 400);

    const ip = request.headers.get('CF-Connecting-IP') || 'unknown';
    const limiter = env.LIMITS.get(env.LIMITS.idFromName('global'));
    const quota = await (await limiter.fetch('https://limits/check', {
      method: 'POST',
      body: JSON.stringify({
        device, ip,
        perDevice: +env.DAILY_PER_DEVICE || 20,
        perIp: +env.DAILY_PER_IP || 60,
        total: +env.DAILY_TOTAL || 500,
      }),
    })).json();
    if (!quota.ok) return reply({ error: 'limit', reason: quota.reason, left: 0 }, 429);

    const r = await fetch('https://api.anthropic.com/v1/messages', {
      method: 'POST',
      headers: {
        'content-type': 'application/json',
        'x-api-key': env.ANTHROPIC_API_KEY,
        'anthropic-version': '2023-06-01',
      },
      body: JSON.stringify({
        model: env.MODEL || 'claude-haiku-5-5',
        max_tokens: 1200,
        system: SYSTEM,
        messages: [{ role: 'user', content: prompt }],
      }),
    });
    if (!r.ok) return reply({ error: r.status === 429 ? 'busy' : 'upstream', status: r.status }, 502);
    const j = await r.json();
    const text = (j.content || []).filter((c) => c.type === 'text').map((c) => c.text).join('');
    return reply({ text, left: quota.left });
  },
};
