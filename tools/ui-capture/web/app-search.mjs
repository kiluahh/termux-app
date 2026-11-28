import puppeteer from 'puppeteer-core';
const [base, out1] = process.argv.slice(2);
const browser = await puppeteer.launch({ executablePath: '/usr/bin/google-chrome', headless: 'new', args: ['--no-sandbox','--disable-gpu','--disable-dev-shm-usage'] });
const page = await browser.newPage();
await page.setViewport({ width: 430, height: 900, deviceScaleFactor: 2 });
const errs = [];
page.on('pageerror', (e) => errs.push(e.message.slice(0, 140)));
await page.goto(`${base}/kilux-app.html`, { waitUntil: 'networkidle2' });
await new Promise((r) => setTimeout(r, 4000));
await page.click('#menu');
await new Promise((r) => setTimeout(r, 700));
const allRows = await page.evaluate(() => document.querySelectorAll('#session-rows [role="treeitem"]').length);
// open search
await page.evaluate(() => document.querySelector('.kw-section-actions button')?.click());
await new Promise((r) => setTimeout(r, 400));
await page.type('.kw-search input', '当前');
await new Promise((r) => setTimeout(r, 500));
const filtered = await page.evaluate(() => ({
  rows: document.querySelectorAll('#session-rows [role="treeitem"]').length,
  titles: [...document.querySelectorAll('#session-rows [role="treeitem"]')].slice(0, 3).map((el) => (el.innerText || '').trim()),
  hasSearch: document.querySelector('.kw-search input') !== null,
}));
await page.screenshot({ path: out1 });
// clear and switch to flat list mode
await page.evaluate(() => { const b = document.querySelector('.kw-search button'); b?.click(); });
await new Promise((r) => setTimeout(r, 300));
await page.evaluate(() => document.querySelector('.kw-section-actions button:last-child')?.click());
await new Promise((r) => setTimeout(r, 500));
const flat = await page.evaluate(() => {
  const items = [...document.querySelectorAll('button[role="menuitem"]')]
    .filter((el) => (el.textContent || '').trim() === '单列表');
  items[0]?.click();
  return items.length;
});
await new Promise((r) => setTimeout(r, 600));
const afterFlat = await page.evaluate(() => ({
  projectRow: document.querySelector('.kw-project') !== null,
  rows: document.querySelectorAll('#session-rows [role="treeitem"]').length,
}));
console.log(JSON.stringify({ allRows, filtered, menuItems: flat, afterFlat, errs: errs.slice(0, 2) }, null, 1));
await browser.close();
