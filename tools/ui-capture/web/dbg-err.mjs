import puppeteer from 'puppeteer-core';
const [base, file] = process.argv.slice(2);
const browser = await puppeteer.launch({ executablePath: '/usr/bin/google-chrome', headless: 'new', args: ['--no-sandbox','--disable-gpu'] });
const page = await browser.newPage();
const errs = [];
page.on('pageerror', (e) => errs.push((e.stack || e.message || '').slice(0, 300)));
await page.goto(`${base}/kilux-gallery.html#${encodeURIComponent(file)}`, { waitUntil: 'domcontentloaded' });
await new Promise((r) => setTimeout(r, 6000));
const out = await page.evaluate(async () => {
  const label = document.getElementById('files').querySelector('button[aria-current="true"]')?.textContent
    ?? location.hash.slice(1).split('|')[0];
  return { label, error: (() => { const e = document.getElementById('error'); return e.hidden ? null : e.textContent })(),
           status: document.getElementById('status').textContent };
});
console.log(JSON.stringify({ ...out, errs: errs.slice(0, 2) }, null, 1));
await browser.close();
