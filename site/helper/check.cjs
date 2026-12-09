// clicks through the page at both widths, in both languages and themes, and takes the pictures in shots/. node check.cjs
const http = require('http'), fs = require('fs'), path = require('path'), assert = require('assert'), { launch } = require('../../l/tools/lib.cjs');
const root = path.join(__dirname, '../..'), type = { '.html': 'text/html', '.js': 'text/javascript', '.css': 'text/css', '.woff2': 'font/woff2' }, rec = require('./recorded.json');
(async () => {
  const server = http.createServer((q, a) => { const f = path.join(root, new URL(q.url, 'http://x').pathname); fs.readFile(f, (e, b) => { a.writeHead(e ? 404 : 200, { 'content-type': type[path.extname(f)] || '' }); a.end(b); }); }).listen(0, '127.0.0.1');
  await new Promise(r => server.on('listening', r)); const at = `http://127.0.0.1:${server.address().port}/m/helper/demo.html`, b = await launch(), bad = [];
  for (const w of [736, 390]) for (const lang of ['en', 'zh']) for (const theme of ['light', 'dark']) {
    const c = await b.newContext({ viewport: { width: w, height: w > 400 ? 615 : 430 }, hasTouch: w < 400, deviceScaleFactor: 2 }), p = await c.newPage(), r = rec[lang];
    p.on('console', m => m.type() === 'error' && bad.push(m.text() + ' ' + m.location().url)); p.on('pageerror', e => bad.push(String(e)));
    await p.goto(`${at}?${lang}&${theme}`); await p.evaluate(() => document.fonts.ready);
    const box = p.locator('#here > div'), tall = async () => (await box.boundingBox()).height, shot = n => p.screenshot({ path: `${__dirname}/shots/${w}-${lang}-${theme}-${n}.png` }), h = await tall();
    assert(h <= (w > 400 ? 615 : 430)); await shot('1-asking');
    for (const [i, name] of ['yes', 'no'].entries()) {
      await p.getByRole('button').nth(i).click(); await p.waitForTimeout(150); assert.equal(await tall(), h);
      await p.getByText(r[name].lines.at(-1).text).waitFor({ timeout: 5000 }); await p.waitForTimeout(100); assert.equal(await tall(), h);
      assert(await p.locator('[role=log]').evaluate(l => { const a = l.getBoundingClientRect(), z = l.firstElementChild.lastElementChild.getBoundingClientRect(); return z.top >= a.top && (z.bottom <= a.bottom || z.height > a.height - 30); }), 'the last words are out of sight'); assert.equal(await p.getByText(lang === 'zh' ? '已退款' : 'Refunded', { exact: true }).count(), name === 'yes' ? 1 : 0); await shot(i + 2 + '-' + name);
      await p.getByRole('button').click(); assert.equal(await p.getByRole('button').count(), 2); assert.equal(await tall(), h);
    }
    await p.keyboard.press('Tab'); await p.keyboard.press('Enter'); await p.getByText(r.yes.lines.at(-1).text).waitFor({ timeout: 5000 }); // keyboard alone
    const small = await p.evaluate(() => ({ x: document.documentElement.scrollWidth - innerWidth, font: Math.min(...[...document.querySelectorAll('#here *')].filter(e => [...e.childNodes].some(n => n.nodeType === 3)).map(e => parseFloat(getComputedStyle(e).fontSize))), tap: Math.min(...[...document.querySelectorAll('#here button')].map(e => e.getBoundingClientRect().height)) }));
    assert(small.x <= 0 && small.font >= 14 && small.tap >= 44, JSON.stringify(small)); await c.close();
  }
  await b.close(); server.close(); assert.deepEqual(bad, []); console.log('ok', bad.length, 'errors');
})().catch(e => { console.error(e); process.exit(1); });
