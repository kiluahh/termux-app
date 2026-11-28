import puppeteer from 'puppeteer-core';
const [base, out] = process.argv.slice(2);
const browser = await puppeteer.launch({ executablePath: '/usr/bin/google-chrome', headless: 'new', args: ['--no-sandbox','--disable-gpu','--disable-dev-shm-usage'] });
const page = await browser.newPage();
await page.setViewport({ width: 430, height: 900, deviceScaleFactor: 2 });
await page.goto(`${base}/kilux-app.html`, { waitUntil: 'networkidle2' });
await new Promise((r) => setTimeout(r, 4000));
await page.click('#menu');
await new Promise((r) => setTimeout(r, 800));
const opened = await page.evaluate(() => document.querySelectorAll('#session-rows [role="treeitem"]').length);
// collapse
await page.evaluate(() => document.querySelector('.kw-project')?.click());
await new Promise((r) => setTimeout(r, 500));
const collapsed = await page.evaluate(() => ({
  rows: document.querySelectorAll('#session-rows [role="treeitem"]').length,
  expanded: document.querySelector('.kw-project')?.getAttribute('aria-expanded'),
}));
// expand again and open the first session
await page.evaluate(() => document.querySelector('.kw-project')?.click());
await new Promise((r) => setTimeout(r, 500));
const clicked = await page.evaluate(() => {
  const row = document.querySelector('#session-rows [role="treeitem"]');
  if (!row) return null;
  const text = (row.innerText || '').trim();
  row.click();
  return text;
});
await new Promise((r) => setTimeout(r, 2500));
const chat = await page.evaluate(() => document.getElementById('chat').innerText.replace(/\n+/g, ' | ').slice(0, 120));
console.log(JSON.stringify({ opened, collapsed, clicked, chat }, null, 1));
await page.click('#menu');
await new Promise((r) => setTimeout(r, 700));
await page.screenshot({ path: out });
await browser.close();
