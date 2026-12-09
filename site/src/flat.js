// No WebGL: one still of the same field on a 2D canvas.
function Flat(cv) {
  const x = cv.getContext('2d'); let W, H, L, dpr, was; if (!x) return null;
  const leaf = (rx, ry, len, half, lean, curl, pow, color) => {
    const N = len > 300 ? 60 : 12, a = [], b = []; let px = rx, py = ry;
    for (let i = 0; i <= N; i++) { const s = i / N, t = lean + curl * s ** pow, w = half * (1 - s * s) ** .85; a.push([px - Math.cos(t) * w, py - Math.sin(t) * w]); b.unshift([px + Math.cos(t) * w, py + Math.sin(t) * w]); px += Math.sin(t) * len / N; py -= Math.cos(t) * len / N; }
    x.fillStyle = color; x.beginPath(); [...a, ...b].forEach(p => x.lineTo(...p)); x.fill();
  };
  return { still: true, size(w, h, r, l) { W = w; H = h; L = l; dpr = Math.min(r, 1.5); cv.width = w * dpr; cv.height = h * dpr; was = null; },
    draw(s) {
      if (s.dark === was) return; was = s.dark;
      x.setTransform(dpr, 0, 0, dpr, 0, 0); x.clearRect(0, 0, W, H); let q = 5; const r = () => (q = q * 16807 % 2147483647) / 2147483647, n = Math.round(W * 1.4), [l, t, e, b] = L.win;
      x.save(); x.beginPath(); x.rect(L.frame[0], L.frame[1], L.frame[2] - L.frame[0], L.frame[3] - L.frame[1]); x.clip();
      for (let i = 0; i < n; i++) { const u = i / n, X = r() * W, inWin = X > l - 30 && X < e + 30, top = inWin ? b - 50 * r() * u : L.horizon - (30 + 130 * r()) * (.5 + 1.1 * (X / W) ** 3), k = (s.dark ? 12 + u * 16 : 72 - u * 32) + r() * 7;
        leaf(X, H + 8, H - top, 1 + u * 3.4, (r() - .5) * .2, (r() - .5) * (inWin ? .4 : 1.2), 1.8, `hsl(${84 + r() * 18} ${14 + u * 24}% ${k}%)`); }
      x.clearRect(l, t, e - l, b - t - 62); x.restore();
      for (const h of L.long) leaf(h.x * W, L.horizon + L.focal * L.eye / h.z, h.len * L.focal / h.z, 30, h.lean, h.curl, h.pow, s.dark ? '#4d6a3a' : '#89a354');
    } };
}
