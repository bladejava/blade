// The worker: one loop for both fields. It stops when no field is on screen, the tab is hidden, or the visitor asked for less motion.
const fields = {}, rule = { calm: false, hidden: false }; let raf = 0, last = 0, slow = 0, frames = 0, cap = 2, drawn = 0;
const wake = () => { raf ||= requestAnimationFrame(frame); };
const fit = f => { const s = f.size; if (s && f.skin) { if (!f.grass) { let g; try { g = Grass(f.canvas); } catch (e) { console.warn('Blade: no WebGL field,', e.message); } f.grass = g || Flat(f.canvas); } f.grass?.size(s.W, s.H, Math.min(s.dpr, cap), s.layout); } };
function frame(now) {
  raf = 0; const gap = (now - last) / 1000, dt = Math.min(.05, gap); last = now; let more = false;
  for (const f of Object.values(fields)) { if (!f.on || !f.size || !f.skin) continue; if (!f.grass) fit(f); if (!f.grass) continue; const g = f.state, live = !rule.calm && !f.grass.still;
    if (live) { g.t += dt; g.run += dt; g.ps += ((g.want || 0) - g.ps) * Math.min(1, dt * 7); g.cam += ((g.aim || 0) - g.cam) * Math.min(1, dt * 3); more = true; }
    f.grass.draw({ ...g, ...(rule.calm && { t: 3.4, run: 99, ps: 0, cam: 0 }), ...f.skin }); drawn++; }
  if (more && gap < .2) { slow += gap; if (++frames === 50) { if (slow / 50 > .021 && cap > .8) { cap = Math.max(.8, Math.min(cap, 2) * .78); Object.values(fields).forEach(f => f.grass && fit(f)); } slow = frames = 0; postMessage({ drawn, cap }); } }
  if (more && !rule.hidden) wake();
}
onmessage = ({ data: m }) => {
  if (m.id < 0) Object.assign(rule, { calm: m.calm, hidden: m.hidden });
  else { const f = fields[m.id] ??= { state: { t: 0, run: m.id ? 99 : .55, px: -999, py: 0, ps: 0, cam: 0 } };
    if (m.canvas) { f.canvas = m.canvas; m.canvas.addEventListener('webglcontextlost', () => { f.on = false; }); }
    if (m.pointer) { Object.assign(f.state, m.pointer); return; }
    if ('on' in m) f.on = m.on; if (m.skin) f.skin = m.skin; if (m.size) { f.size = m.size; if (f.grass) fit(f); } }
  wake();
};
