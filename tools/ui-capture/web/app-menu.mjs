import puppeteer from 'puppeteer-core';
const [base, out] = process.argv.slice(2);
const browser = await puppeteer.launch({ executablePath: '/usr/bin/google-chrome', headless: 'new', args: ['--no-sandbox','--disable-gpu','--disable-dev-shm-usage'] });
const page = await browser.newPage();
await page.setViewport({ width: 430, height: 900, deviceScaleFactor: 2 });
const errs = [];
page.on('pageerror', (e) => errs.push(e.message.slice(0, 140)));
await page.goto(`${base}/kilux-app.html`, { waitUntil: 'networkidle2' });
await new Promise((r) => setTimeout(r, 4000));
await page.click('#menu');
await new Promise((r) => setTimeout(r, 700));
// open the view-options menu
const opened = await page.evaluate(() => {
  const btn = [...document.querySelectorAll('#session-rows button')].find((b) => (b.getAttribute('aria-label') || '').includes('分组') || (b.getAttribute('aria-label') || '').includes('显示') || b.querySelector('svg'));
  const target = [...document.querySelectorAll('.kw-section-actions button')][1];
  target?.click();
  return !!target;
});
await new Promise((r) => setTimeout(r, 700));
const menu = await page.evaluate(() => ({
  items: [...document.querySelectorAll('[role="menuitem"], [role="menu"] *')].map((el) => (el.textContent || '').trim()).filter((t) => t && t.length < 20).slice(0, 20),
  hasMenu: document.querySelector('[role="menu"]') !== null,
}));
console.log(JSON.stringify({ opened, ...menu, errs: errs.slice(0, 2) }, null, 1));
await page.screenshot({ path: out });
await browser.close();
