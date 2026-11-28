import puppeteer from 'puppeteer-core';
const [base, out] = process.argv.slice(2);
const browser = await puppeteer.launch({ executablePath: '/usr/bin/google-chrome', headless: 'new', args: ['--no-sandbox','--disable-gpu','--disable-dev-shm-usage'] });
const page = await browser.newPage();
await page.setViewport({ width: 430, height: 900, deviceScaleFactor: 2 });
const logs = [];
page.on('pageerror', (e) => logs.push(e.message.slice(0, 160)));
await page.goto(`${base}/kilux-app.html`, { waitUntil: 'networkidle2' });
await new Promise((r) => setTimeout(r, 3500));
await page.click('#menu');
await new Promise((r) => setTimeout(r, 800));
const info = await page.evaluate(() => ({
  drawerNodes: document.getElementById('drawer').querySelectorAll('*').length,
  drawerText: document.getElementById('drawer').innerText.slice(0, 300),
  open: document.body.classList.contains('drawer-open'),
}));
console.log(JSON.stringify(info, null, 1));
console.log('errors:', logs.slice(0, 3).join(' | '));
await page.screenshot({ path: out });
await browser.close();
