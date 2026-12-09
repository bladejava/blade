{
const $ = (s, r = document) => r.querySelector(s), $$ = (s, r = document) => [...r.querySelectorAll(s)], root = document.documentElement;
const calm = matchMedia('(prefers-reduced-motion:reduce)'), night = matchMedia('(prefers-color-scheme:dark)');
const el = (tag, props, ...kids) => { const e = Object.assign(document.createElement(tag), props); e.append(...kids); return e; };

// ---- mobile FAQ accordions & unified interactive tabs across #philosophy, #included, #live
$$('.asked > div').forEach((item, i) => { const dt = $('dt', item), dd = $('dd', item), b = el('button', { type: 'button', className: 'faq-btn' }, el('span', { innerHTML: dt.innerHTML }), el('i', { className: 'faq-chev' }));
  const set = on => { b.setAttribute('aria-expanded', on); dd.classList.toggle('mob-closed', !on); }; b.onclick = () => set(b.getAttribute('aria-expanded') !== 'true'); set(!i); dt.replaceChildren(b); });
$$('.give').forEach(b => b.addEventListener('click', () => setTimeout(() => { if (window.bladeCopied === false) { b.classList.add('err'); setTimeout(() => b.classList.remove('err'), 1800); } }, 60)));
$$('.card').forEach(c => c.addEventListener('pointermove', e => { const r = c.getBoundingClientRect(); c.style.setProperty('--mx', e.clientX - r.left + 'px'); c.style.setProperty('--my', e.clientY - r.top + 'px'); }));

// ---- interactive below-fold visuals: #stack cross-layer highlight + typo demo, #philosophy 3-view tabs, #included category + code peek, #live platform & terminal tabs
const trio = $('.trio');
if (trio) {
  const syms = $$('.sym', trio), breakBtn = $('.break-btn', trio), errBox = $('.break-err', trio), us = $$('pre u', trio);
  let activeSym = 'cutout', broken = false;
  const paintStack = () => {
    syms.forEach(b => b.setAttribute('aria-pressed', !broken && b.dataset.sym === activeSym));
    breakBtn.setAttribute('aria-pressed', broken);
    trio.classList.toggle('is-broken', broken);
    errBox.hidden = !broken;
    us.forEach(u => {
      const orig = u.dataset.orig ?? (u.dataset.orig = u.textContent);
      const isJavaCut = broken && orig === 'cutout' && u.closest('[data-layer=java]');
      u.textContent = isJavaCut ? 'cutuot' : orig;
      u.classList.toggle('u-err', isJavaCut);
      u.classList.toggle('u-lit', !broken && orig === activeSym);
    });
  };
  syms.forEach(b => { b.onclick = () => { broken = false; activeSym = b.dataset.sym; paintStack(); }; b.onpointerenter = () => { if (!broken) { activeSym = b.dataset.sym; paintStack(); } }; });
  breakBtn.onclick = () => { broken = !broken; if (broken) activeSym = 'cutout'; paintStack(); };
  paintStack();
}
const wireTabs = (btnSel, attr, onPick) => {
  const bs = $$(btnSel);
  bs.forEach((b, i) => {
    const go = x => { bs.forEach(t => { t.setAttribute('aria-selected', t === x); t.tabIndex = t === x ? 0 : -1; }); onPick(x.dataset[attr], x); };
    b.onclick = () => go(b);
    b.onkeydown = e => { const to = { ArrowRight: i + 1, ArrowLeft: i - 1, Home: 0, End: -1 }[e.key]; if (to === undefined) return; e.preventDefault(); const n = bs.at(to % bs.length); n.focus(); go(n); };
  });
};
wireTabs('.phil-bar button', 'phil', id => $$('[data-phil-panel]').forEach(p => { p.hidden = p.dataset.philPanel !== id; }));
const showPeek = id => {
  $$('.peek-tabs button').forEach(t => { const on = t.dataset.peek === id; t.setAttribute('aria-selected', on); t.tabIndex = on ? 0 : -1; });
  $$('[data-peek-panel]').forEach(p => { p.hidden = p.dataset.peekPanel !== id; });
};
wireTabs('.peek-tabs button', 'peek', showPeek);
wireTabs('.incl-bar button', 'cat', (id, btn) => {
  $$('[data-cat-panel]').forEach(p => { p.hidden = p.dataset.catPanel !== id; });
  if (btn?.dataset.peekLink) showPeek(btn.dataset.peekLink);
});
const termBadges = { compose: 'app + postgres:18', docker: 'EXPOSE 9000', boot: '200 OK' };
const showTerm = id => {
  $$('.term-tabs button').forEach(t => { const on = t.dataset.term === id; t.setAttribute('aria-selected', on); t.tabIndex = on ? 0 : -1; });
  $$('[data-term-panel]').forEach(p => { p.hidden = p.dataset.termPanel !== id; });
  const badge = $('[data-term-badge]'); if (badge && termBadges[id]) badge.textContent = termBadges[id];
};
wireTabs('.term-tabs button', 'term', showTerm);
const platData = root.lang.startsWith('zh')
  ? {
      compose: ['任何装了 Docker 的机器', 'docker compose up --build', '一行拉起应用与 Postgres 18（C.UTF-8），自带健康检查与数据卷', 'compose'],
      dokploy: ['只需填 3 个环境变量', 'DATABASE_URL · BLADE_URL · BLADE_SECRET', '连 Git 仓库 → 选 Dockerfile 构建 → 绑 Postgres 与域名', 'docker'],
      coolify: ['只需填 3 个环境变量', 'DATABASE_URL · BLADE_URL · BLADE_SECRET', '新建 Git Resource → 自动识别 Dockerfile → 配域名与 HTTPS', 'docker'],
      railway: ['只需填 3 个环境变量', 'DATABASE_URL · BLADE_URL · BLADE_SECRET', 'New Project → Deploy from GitHub → 加 Postgres 服务', 'docker'],
    }
  : {
      compose: ['Any machine with Docker', 'docker compose up --build', 'Starts app + Postgres 18 (C.UTF-8) with healthcheck and volume', 'compose'],
      dokploy: ['Set 3 env vars', 'DATABASE_URL · BLADE_URL · BLADE_SECRET', 'Connect repo → pick Dockerfile → attach Postgres & domain', 'docker'],
      coolify: ['Set 3 env vars', 'DATABASE_URL · BLADE_URL · BLADE_SECRET', 'New Git resource → detects Dockerfile → attach Postgres & HTTPS', 'docker'],
      railway: ['Set 3 env vars', 'DATABASE_URL · BLADE_URL · BLADE_SECRET', 'New project → Deploy from GitHub → add Postgres service', 'docker'],
    };
wireTabs('.plat-tabs button', 'plat', id => {
  const row = platData[id]; if (!row) return;
  const lbl = $('[data-plat-lbl]'), cmd = $('[data-plat-cmd]'), tip = $('[data-plat-tip]');
  if (lbl) lbl.textContent = row[0]; if (cmd) cmd.textContent = row[1]; if (tip) tip.textContent = row[2];
  showTerm(row[3]);
});

// ---- the programs in the first screen; all but the first are fetched when somebody goes for their tab
const apps = $$('.tabs button'), panelOf = b => $('#' + b.getAttribute('aria-controls')), isZh = () => root.lang.startsWith('zh');
// going near a tab fetches its program; it starts when the tab is open, so that nothing plays unseen
const fetchApp = b => { const box = $('.app', panelOf(b)); if (box && !box.code) { const css = el('link', { rel: 'stylesheet', href: box.dataset.css }); box.code = Promise.all([import(box.dataset.js), new Promise((ok, no) => { css.onload = ok; css.onerror = no; document.head.prepend(css); })]).then(([x]) => x); box.code.catch(() => { box.code = null; }); } return box; };
const showState = (box, msg, retry) => { box.replaceChildren(el('div', { className: 'app-state', role: retry ? 'alert' : 'status' }, ...(retry ? [] : [el('span', { className: 'spin', 'aria-hidden': 'true' })]), el('span', { textContent: msg }), ...(retry ? [el('button', { type: 'button', className: 'btn sm quiet', textContent: isZh() ? '重试' : 'Retry', onclick: retry })] : []))); };
const startApp = b => { const box = fetchApp(b); if (!box || box.started) return; box.started = true; showState(box, isZh() ? '加载中…' : 'Loading…'); box.code.then(x => { box.replaceChildren(); x.mount(box, isZh() ? 'zh' : 'en'); }, () => { box.started = false; showState(box, isZh() ? '加载失败，请重试。' : 'Could not load this example.', () => startApp(b)); }); };
const pick = b => { startApp(b); apps.forEach(x => { x.setAttribute('aria-selected', x === b); x.tabIndex = x === b ? 0 : -1; }); $$('[data-app]').forEach(x => { x.hidden = x.dataset.app !== b.id.slice(2); }); };
apps.forEach((b, i) => { b.onclick = () => pick(b); b.onpointerenter = b.onfocus = () => fetchApp(b); b.onkeydown = e => { const to = { ArrowRight: i + 1, ArrowLeft: i - 1, Home: 0, End: -1 }[e.key]; if (to === undefined) return; e.preventDefault(); const n = apps.at(to % apps.length); n.focus(); pick(n); }; });

// ---- the fields of grass are drawn by field.js in a worker, so they never hold up the page
const common = W => ({ blades: Math.min(11000, Math.max(2600, W * 5.2)), near: 1.15, far: 13, seg: 12, eye: .66, cut: .53 });
// the field stands behind the photo: its horizon is a little above the photo's lower edge
const none = [-999, -999, -998, -998];
const layoutHero = (box, W, H) => { const o = box.getBoundingClientRect(), p = $('.product', box).getBoundingClientRect(), wide = W > 940; return { ...common(W), horizon: p.top + 48 + p.width * (W > 640 ? 9 / 16 : 2 / 3) - o.top + (wide ? 36 : 18), focal: wide ? 900 : 620, low: .56, deep: 99, win: none, frame: [-60, -60, W + 60, H + 60], long: [] }; };
const layoutEnd = (box, W, H) => ({ ...common(W), horizon: H - 112, focal: 820, low: .76, deep: 99, win: none, frame: [-60, -60, W + 60, H + 60], long: [] });
let worker; const fields = [];
const rgb = v => { const c = el('i'); c.style.color = `var(${v})`; root.append(c); const a = getComputedStyle(c).color.match(/[\d.]+/g).slice(0, 3).map(x => x / 255); c.remove(); return a; };
const isDark = () => root.dataset.theme ? root.dataset.theme === 'dark' : night.matches;
const tell = (id, m) => worker?.postMessage({ id, ...m }), skin = () => { const fog = rgb('--mid'), dark = isDark(); tell(0, { skin: { dark, fog } }); tell(1, { skin: { dark: true, fog: [.055, .14, .09] } }); };
const rules = () => tell(-1, { calm: calm.matches, hidden: document.hidden });
function field(id, box, layout) {
  const cv = $('.field', box), fit = () => { const W = box.clientWidth, H = box.clientHeight; tell(id, { size: { W, H, dpr: Math.min(devicePixelRatio || 1, 2, Math.sqrt(6.2e6 / (W * H))), layout: layout(box, W, H) } }); };
  if (!cv.transferControlToOffscreen) return; // a browser from before 2023 gets the page without grass
  const canvas = cv.transferControlToOffscreen(); worker.postMessage({ id, canvas }, [canvas]);
  fields[id] = fit; new ResizeObserver(fit).observe(box);
  new IntersectionObserver(([e]) => tell(id, { on: e.isIntersecting })).observe(box);
  let moved; box.addEventListener('pointermove', e => { if (e.pointerType !== 'mouse' || moved) return; moved = requestAnimationFrame(() => { moved = 0; const o = box.getBoundingClientRect(); tell(id, { pointer: { px: e.clientX - o.left, py: e.clientY - o.top, want: 1, aim: ((e.clientX - o.left) / o.width - .5) * .05 } }); }); });
  box.addEventListener('pointerleave', () => tell(id, { pointer: { want: 0 } }));
}
const grow = () => { try { worker = new Worker('{field}'); } catch { return; } worker.onmessage = e => { window.bladeField = e.data; }; field(0, $('.hero'), layoutHero); field(1, $('.end'), layoutEnd); skin(); rules(); document.fonts?.ready.then(() => fields[0]?.()); };
const later = window.requestIdleCallback || (f => setTimeout(f, 200)); document.readyState === 'complete' ? later(grow) : addEventListener('load', () => later(grow));
document.addEventListener('visibilitychange', rules); calm.addEventListener('change', rules); night.addEventListener('change', skin);
new MutationObserver(() => { skin(); }).observe(root, { attributes: true, attributeFilter: ['data-theme'] });
}
