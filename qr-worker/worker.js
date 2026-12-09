// 네컷 포토부스 QR 받기 서버 (Cloudflare Worker + KV)
// 사진은 KEEP_DAYS 일 뒤 KV에서 자동으로 지워져요.
const KEEP_DAYS = 7;
const ALLOW = ['https://skycow10-star.github.io', 'http://localhost:8765', 'http://127.0.0.1:8765'];
const MAX_JPG = 6 * 1024 * 1024, MAX_GIF = 12 * 1024 * 1024;

function cors(req) {
  const o = req.headers.get('Origin') || '';
  return { 'Access-Control-Allow-Origin': ALLOW.includes(o) ? o : ALLOW[0], 'Access-Control-Allow-Methods': 'POST, OPTIONS', 'Vary': 'Origin' };
}
const esc = s => String(s).replace(/[&<>"]/g, c => ({ '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;' }[c]));

function page(title, body) {
  return new Response(`<!DOCTYPE html><html lang="ko"><head><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1">
<meta name="robots" content="noindex"><title>${esc(title)}</title><style>
body{margin:0;background:#fff3f7;color:#3b2a33;font-family:system-ui,"Apple SD Gothic Neo","Noto Sans KR",sans-serif;text-align:center;padding:20px 16px 40px}
h1{font-size:22px;margin:8px 0 4px}p{color:#8a6b79;font-size:15px;line-height:1.6;margin:6px 0 16px}
.ph{display:block;max-width:min(360px,90vw);margin:0 auto 12px;border-radius:8px;box-shadow:0 6px 20px #d9658f44;background:#fff}
a.b{display:block;max-width:360px;margin:0 auto 22px;padding:14px;border-radius:999px;background:#ff4f8b;color:#fff;font-weight:800;text-decoration:none;font-size:17px}
</style></head><body>${body}</body></html>`, { headers: { 'Content-Type': 'text/html; charset=utf-8', 'Cache-Control': 'no-store', 'X-Robots-Tag': 'noindex' } });
}

export default {
  async fetch(req, env) {
    const u = new URL(req.url);
    if (req.method === 'OPTIONS') return new Response(null, { headers: cors(req) });

    if (req.method === 'POST' && u.pathname === '/up') {
      const h = cors(req);
      if (!ALLOW.includes(req.headers.get('Origin') || '')) return new Response('forbidden', { status: 403, headers: h });
      let fd; try { fd = await req.formData(); } catch { return new Response('bad', { status: 400, headers: h }); }
      const strip = fd.get('strip'), gif = fd.get('gif');
      if (!strip || typeof strip === 'string' || strip.type !== 'image/jpeg' || strip.size > MAX_JPG) return new Response('bad', { status: 400, headers: h });
      const hasGif = gif && typeof gif !== 'string' && gif.type === 'image/gif' && gif.size <= MAX_GIF;
      const id = [...crypto.getRandomValues(new Uint8Array(12))].map(b => b.toString(36).padStart(2, '0')).join('').slice(0, 18);
      const ttl = KEEP_DAYS * 86400, exp = Date.now() + ttl * 1000;
      await env.PHOTOS.put(id + ':s', await strip.arrayBuffer(), { expirationTtl: ttl });
      if (hasGif) await env.PHOTOS.put(id + ':g', await gif.arrayBuffer(), { expirationTtl: ttl });
      await env.PHOTOS.put(id + ':m', JSON.stringify({ gif: !!hasGif, exp }), { expirationTtl: ttl });
      return new Response(JSON.stringify({ id, url: u.origin + '/p/' + id, exp }), { headers: { ...h, 'Content-Type': 'application/json' } });
    }

    let m = u.pathname.match(/^\/p\/([a-z0-9]{10,24})$/);
    if (req.method === 'GET' && m) {
      const meta = await env.PHOTOS.get(m[1] + ':m', 'json');
      if (!meta) return page('사진이 없어요', '<h1>사진을 찾을 수 없어요</h1><p>보관 기간이 지나 자동으로 지워졌어요.</p>');
      const d = new Date(meta.exp + 9 * 3600 * 1000), until = `${d.getUTCMonth() + 1}월 ${d.getUTCDate()}일`;
      const id = m[1];
      return page('네컷 사진', `<h1>네컷 사진이 도착했어요</h1>
<p>사진을 길게 눌러 저장하거나 아래 버튼을 눌러 주세요.<br>${until}에 자동으로 지워져요.</p>
<img class="ph" src="/i/${id}/strip.jpg" alt="네컷 사진"><a class="b" href="/i/${id}/strip.jpg" download="photo4cut_${id}.jpg">사진 저장</a>
${meta.gif ? `<img class="ph" src="/i/${id}/anim.gif" alt="움짤"><a class="b" href="/i/${id}/anim.gif" download="photo4cut_${id}.gif">움짤 저장</a>` : ''}`);
    }

    m = u.pathname.match(/^\/i\/([a-z0-9]{10,24})\/(strip\.jpg|anim\.gif)$/);
    if (req.method === 'GET' && m) {
      const jpg = m[2] === 'strip.jpg';
      const buf = await env.PHOTOS.get(m[1] + (jpg ? ':s' : ':g'), 'arrayBuffer');
      if (!buf) return new Response('not found', { status: 404 });
      return new Response(buf, { headers: { 'Content-Type': jpg ? 'image/jpeg' : 'image/gif', 'Cache-Control': 'private, max-age=86400', 'X-Robots-Tag': 'noindex' } });
    }
    return new Response('not found', { status: 404 });
  }
};
