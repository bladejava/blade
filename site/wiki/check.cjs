// demo.html by hand: both languages, both themes, desktop and phone; every button, sizes, no errors, nothing asked of a server. Pictures in shots/.
const http = require('http'), fs = require('fs'), path = require('path'), root = path.resolve(__dirname, '../..'), T = { html: 'text/html', js: 'text/javascript', css: 'text/css', woff2: 'font/woff2' };
const s = http.createServer((q, r) => fs.readFile(path.join(root, new URL(q.url, 'http://x').pathname), (e, b) => e ? r.writeHead(404).end() : r.writeHead(200, { 'Content-Type': T[q.url.split('?')[0].split('.').pop()] || 'text/plain' }).end(b))).listen(0, '127.0.0.1', async () => {
  const U = `http://127.0.0.1:${s.address().port}/m/wiki/demo.html`, real = require('./recorded.json'), b = await require('../../l/tools/lib.cjs').launch(); let bad = 0; const ok = (n, pass, i = '') => { bad += !pass; console.log(pass ? 'ok  ' : 'FAIL', n, pass ? '' : JSON.stringify(i)); };
  for (const lang of ['en', 'zh']) for (const theme of ['light', 'dark']) for (const width of [736, 390]) {
    const name = `${lang}-${theme}-${width}`, phone = width === 390, c = await b.newContext({ viewport: { width, height: phone ? 844 : 640 }, hasTouch: phone, isMobile: phone, deviceScaleFactor: 2 }), p = await c.newPage(), errors = [], asked = [], heights = new Set();
    p.on('pageerror', e => errors.push(e.message)); p.on('console', m => m.type() === 'error' && errors.push(m.text())); p.on('request', r => /fetch|xhr|eventsource/.test(r.resourceType()) && asked.push(r.url()));
    const high = async () => heights.add(await p.locator('#wiki').evaluate(e => e.offsetHeight)), shot = n => p.locator('#wiki').screenshot({ path: `${__dirname}/shots/${name}-${n}.png` }), press = async l => { await (phone ? l.tap() : l.click()); await high(); };
    const all = () => phone ? press(p.locator('header button')) : null, small = () => p.evaluate(() => [...document.querySelectorAll('#wiki :is(button,summary)')].filter(e => e.offsetParent && e.getBoundingClientRect().height < 44).map(e => e.innerText).concat([...document.querySelectorAll('#wiki *')].filter(e => e.offsetParent && parseFloat(getComputedStyle(e).fontSize) < 14).map(e => e.tagName)));
    await p.goto(`${U}?${lang === 'zh' ? 'zh&' : ''}${theme}`); await p.waitForSelector('summary'); await high(); if (theme === 'light') await shot('0-playing');
    for (const [i, one] of real[lang].asked.entries()) {
      if (i) { await all(); await press(p.locator('nav > div').last().getByRole('button').nth(i)); }
      const open = p.locator('[role=status] button'); await open.waitFor(); await high(); await shot(`${i + 1}-answer`); const [, words, title, id] = one.answer.match(/^(.*?)\s*\[(.+)\]\(#(\d+)\)$/s);
      ok(`${name} answer ${i + 1} is the recorded one`, await p.locator('[role=status] p').textContent() === words && await p.locator('summary').count() === one.calls.length);
      await press(p.locator('summary').first()); ok(`${name} the call opens what came back`, await p.locator('details[open] > p').first().textContent() === one.calls[0].result); if (!i) await shot('3-result');
      ok(`${name} sizes`, !(await small()).length, await small());
      await press(open); ok(`${name} its page opens`, await p.locator('article h2').textContent() === title && await p.locator('article p').textContent() === real[lang].pages.find(q => q.id == id).text); if (!i) await shot('4-page');
    }
    for (const q of real[lang].pages) { await all(); if (phone && q.id === 1) await shot('5-list'); await press(p.locator('nav').getByRole('button', { name: q.title, exact: true })); ok(`${name} ${q.title}`, await p.locator('article h2').textContent() === q.title); }
    ok(`${name} one height, no sideways scroll, no errors, no requests`, heights.size === 1 && await p.evaluate(() => document.documentElement.scrollWidth <= innerWidth) && !errors.length && !asked.length, [[...heights], errors, asked]); console.log('     height', [...heights]); await c.close();
  }
  await b.close(); s.close(); process.exit(bad ? 1 : 0);
});
