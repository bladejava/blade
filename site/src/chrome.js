{ // header and footer of the homepage and the docs
const $ = (s, r = document) => r.querySelector(s), $$ = s => [...document.querySelectorAll(s)], root = document.documentElement, zh = root.lang.startsWith('zh');
const bar = () => $('.top')?.classList.toggle('down', scrollY > 8); bar(); addEventListener('scroll', bar, { passive: true });
const isDark = () => root.dataset.theme ? root.dataset.theme === 'dark' : matchMedia('(prefers-color-scheme:dark)').matches;
$$('.theme').forEach(b => { b.onclick = () => { root.dataset.theme = isDark() ? 'light' : 'dark'; try { localStorage.setItem('blume-theme', root.dataset.theme); } catch {} }; });
$$('.lang').forEach(a => { a.addEventListener('click', () => { const target = zh ? 'en' : 'zh'; try { document.cookie = `blade_lang=${target}; Path=/; Max-Age=31536000; SameSite=Lax`; localStorage.setItem('blade-lang', target); } catch {} }); });
const copy = async (b, text) => { let ok = true;
  try { await navigator.clipboard.writeText(text); } catch { const a = Object.assign(document.createElement('textarea'), { value: text }); a.style.cssText = 'position:fixed;opacity:0'; document.body.append(a); a.select(); try { ok = document.execCommand('copy'); } catch { ok = false; } a.remove(); b.focus(); }
  window.bladeCopied = ok && text; b.classList.toggle('ok', ok); clearTimeout(b.t); b.t = setTimeout(() => b.classList.remove('ok'), 2400); return ok; };
$$('[data-copy]').forEach(b => { b.onclick = () => copy(b, b.dataset.copy); });
$$('.copy').forEach(b => { b.onclick = async () => { b.setAttribute('aria-label', await copy(b, $('pre', b.closest('figure')).textContent) ? zh ? '已复制' : 'Copied' : zh ? '复制' : 'Copy'); }; });
const menu = $('#menu'), find = $('#find'), input = $('input', find), hits = $('.hits'), base = location.pathname.startsWith('/m/') ? '/m' : ''; let pages;
const search = async () => {
  pages ??= fetch(base + '/blume-search.json').then(r => r.json()).catch(() => []);
  const q = input.value.trim().toLowerCase(), mine = (await pages).filter(p => (p.locale === 'zh') === zh), at = p => (p.title + ' ' + p.description + ' ' + p.content).toLowerCase().indexOf(q);
  if (q !== input.value.trim().toLowerCase()) return;
  const item = (href, title, text) => { const li = document.createElement('li'), a = li.appendChild(Object.assign(document.createElement('a'), { href })); a.append(Object.assign(document.createElement('b'), { textContent: title }), Object.assign(document.createElement('span'), { textContent: text })); return li; };
  const rank = p => p.title.toLowerCase().includes(q) ? 0 : (p.description || '').toLowerCase().includes(q) ? 1 : 2;
  const found = mine.filter(p => at(p) >= 0).sort((a, b) => rank(a) - rank(b)).slice(0, 20).map(p => item(base + (p.route.replace(/\/+$/, '') || '/'), p.title, p.description));
  hits.replaceChildren(...found); if (!hits.children.length) hits.append(Object.assign(document.createElement('p'), { textContent: zh ? '没找到。换个词试试。' : 'Nothing found. Try another word.' }));
};
if (input) {
  input.oninput = search;
  input.onkeydown = e => { if (e.key === 'Enter' || e.key === 'ArrowDown') { const a = $('a', hits); if (a) { e.preventDefault(); e.key === 'Enter' ? a.click() : a.focus(); } } };
}
if (hits) hits.onkeydown = e => { const all = $$('.hits a'), i = all.indexOf(document.activeElement), to = { ArrowDown: i + 1, ArrowUp: i - 1 }[e.key]; if (to === undefined) return; e.preventDefault(); (all[to] || (to < 0 ? input : all[i])).focus(); };
const open = d => { if (!d || d.open) return; d.showModal(); if (d === find) { input.focus(); input.select(); search(); } };
$$('[data-open]').forEach(b => { b.onclick = () => open($('#' + b.dataset.open)); });
for (const d of [menu, find]) if (d) d.addEventListener('click', e => { if (e.target === d || e.target.closest('[data-close],a')) d.close(); });
addEventListener('keydown', e => { if (e.key === '/' && !e.target.closest?.('input,textarea') && !e.metaKey && !e.ctrlKey || (e.metaKey || e.ctrlKey) && e.key === 'k') { e.preventDefault(); if (!menu?.open) open(find); } });
matchMedia('(min-width:861px)').addEventListener('change', () => menu?.close());
}
