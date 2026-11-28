import puppeteer from 'puppeteer-core';
const [base, file] = process.argv.slice(2);
const browser = await puppeteer.launch({ executablePath: '/usr/bin/google-chrome', headless: 'new', protocolTimeout: 180000,
  args: ['--no-sandbox','--disable-gpu','--disable-dev-shm-usage'] });
const page = await browser.newPage();
const errs = [];
page.on('pageerror', (e) => errs.push(e.message.slice(0, 160)));
page.on('crash', () => errs.push('PAGE CRASHED'));
const url = `${base}/kilux-gallery.html#${encodeURIComponent(file)}`;
await page.goto(url, { waitUntil: 'domcontentloaded', timeout: 60000 });
await new Promise((r) => setTimeout(r, 12000));
const out = await page.evaluate(() => ({
  files: document.querySelectorAll('#files button').length,
  cases: document.querySelectorAll('#cases button').length,
  error: (() => { const e = document.getElementById('error'); return e.hidden ? null : e.textContent.slice(0, 200) })(),
  status: document.getElementById('status').textContent.slice(0, 120),
}));
console.log(JSON.stringify({ ...out, errs: errs.slice(0, 3) }, null, 1));
await browser.close();
