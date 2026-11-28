import puppeteer from 'puppeteer-core';
const [base, out] = process.argv.slice(2);
const browser = await puppeteer.launch({ executablePath: '/usr/bin/google-chrome', headless: 'new', args: ['--no-sandbox','--disable-gpu','--disable-dev-shm-usage'] });
const page = await browser.newPage();
await page.setViewport({ width: 430, height: 900, deviceScaleFactor: 2 });
const errs = [];
page.on('pageerror', (e) => errs.push(e.message.slice(0, 140)));
await page.goto(`${base}/kilux-app.html`, { waitUntil: 'networkidle2' });
await new Promise((r) => setTimeout(r, 2500));
await page.click('[data-composer-input]');
await page.type('[data-composer-input]', '看看当前目录');
await page.keyboard.press('Enter');
await new Promise((r) => setTimeout(r, 5000));
const before = await page.evaluate(() => document.getElementById('chat').innerText.slice(0, 120));
// open drawer and click the capsule
await page.click('#menu');
await new Promise((r) => setTimeout(r, 600));
const clicked = await page.evaluate(() => {
  const btn = [...document.querySelectorAll('#drawer button')].find((b) => (b.getAttribute('aria-label') || '').includes('新建会话'));
  if (btn) { btn.click(); return true; }
  return false;
});
await new Promise((r) => setTimeout(r, 1500));
const after = await page.evaluate(() => ({ chat: document.getElementById('chat').innerText.slice(0, 120), drawerOpen: document.body.classList.contains('drawer-open') }));
await page.click('[data-composer-input]');
await page.type('[data-composer-input]', '第二个会话');
await page.keyboard.press('Enter');
await new Promise((r) => setTimeout(r, 5000));
const second = await page.evaluate(() => document.getElementById('chat').innerText.slice(0, 200));
console.log(JSON.stringify({ clicked, before, afterReset: after, second, errs: errs.slice(0,3) }, null, 1));
await page.screenshot({ path: out });
await browser.close();
