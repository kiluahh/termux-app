import puppeteer from 'puppeteer-core';
const [base, file, idx='0'] = process.argv.slice(2);
const browser = await puppeteer.launch({ executablePath: '/usr/bin/google-chrome', headless: 'new', args: ['--no-sandbox','--disable-gpu'] });
const page = await browser.newPage();
const errs = [];
page.on('pageerror', (e) => errs.push(e.message.slice(0, 120)));
await page.goto(`${base}/kilux-gallery.html#${encodeURIComponent(file)}`, { waitUntil: 'domcontentloaded' });
await new Promise((r) => setTimeout(r, 6000));
const out = await page.evaluate(async (i) => {
  const label = document.getElementById('files').querySelector('button[aria-current="true"]')?.textContent;
  const cases = window.__KILUX_CASES_FOR__(label.replace(' / ', ' · '));
  const name = cases[Number(i)];
  const res = await window.__KILUX_RUN__(label.replace(' / ', ' · '), name);
  return { label, name, res, stageHtml: document.getElementById('stage').innerHTML.slice(0, 160) };
}, idx);
console.log(JSON.stringify({ ...out, errs: errs.slice(0,2) }, null, 1));
await browser.close();
