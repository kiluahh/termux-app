import puppeteer from 'puppeteer-core';
const [base] = process.argv.slice(2);
const browser = await puppeteer.launch({ executablePath: '/usr/bin/google-chrome', headless: 'new', args: ['--no-sandbox','--disable-gpu'] });
const page = await browser.newPage();
await page.setViewport({ width: 430, height: 900 });
await page.goto(`${base}/kilux-app.html`, { waitUntil: 'networkidle2' });
await new Promise((r) => setTimeout(r, 4000));
await page.click('#menu');
await new Promise((r) => setTimeout(r, 600));
const out = await page.evaluate(() => {
  const drawer = document.getElementById('drawer');
  const shell = drawer.children[0];
  const rows = document.getElementById('session-rows');
  const box = (el) => el ? (({ x, y, width, height }) => ({ x: Math.round(x), y: Math.round(y), w: Math.round(width), h: Math.round(height) }))(el.getBoundingClientRect()) : null;
  return {
    drawer: box(drawer), shell: box(shell), rows: box(rows),
    shellStyle: shell ? { height: getComputedStyle(shell).height, overflow: getComputedStyle(shell).overflow, display: getComputedStyle(shell).display } : null,
    rowCount: rows ? rows.children.length : 0,
    firstRowText: rows?.children[0]?.innerText,
  };
});
console.log(JSON.stringify(out, null, 1));
await browser.close();
