const BOT_UA = /bot|crawl|spider|slurp|curl|wget|python|httpie|undici|node|fetch|agent/i;

function readCookie(header, name) {
  if (!header) return null;
  for (const part of header.split(";")) {
    const [k, ...rest] = part.trim().split("=");
    if (k === name) return decodeURIComponent(rest.join("="));
  }
  return null;
}

function prefersChinese(acceptLanguage) {
  if (!acceptLanguage) return false;
  let bestLang = "";
  let bestQ = -1;
  for (const raw of acceptLanguage.split(",")) {
    const [tagPart, ...params] = raw.trim().split(";");
    const tag = (tagPart || "").trim().toLowerCase();
    if (!tag) continue;
    let q = 1;
    for (const p of params) {
      const m = /^q=([0-9.]+)$/i.exec(p.trim());
      if (m) q = Number.parseFloat(m[1]);
    }
    if (Number.isFinite(q) && q > bestQ) {
      bestQ = q;
      bestLang = tag;
    }
  }
  return bestLang.startsWith("zh");
}

export default {
  async fetch(request, env) {
    const url = new URL(request.url);
    if ((request.method === "GET" || request.method === "HEAD") && url.pathname === "/") {
      const accept = request.headers.get("Accept") || "";
      const ua = request.headers.get("User-Agent") || "";
      if (accept.includes("text/html") && !BOT_UA.test(ua)) {
        const pref = readCookie(request.headers.get("Cookie"), "blade_lang");
        const wantZh = pref === "zh" || (!pref && prefersChinese(request.headers.get("Accept-Language")));
        if (wantZh) {
          const dest = new URL("/zh", url);
          dest.search = url.search;
          return new Response(null, {
            status: 302,
            headers: {
              Location: dest.pathname + dest.search,
              Vary: "Accept-Language, Cookie",
              "Cache-Control": "private, no-store",
            },
          });
        }
      }
      const asset = await env.ASSETS.fetch(request);
      const res = new Response(asset.body, asset);
      res.headers.append("Vary", "Accept-Language, Cookie");
      return res;
    }
    return env.ASSETS.fetch(request);
  },
};
