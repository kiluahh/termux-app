import puppeteer from 'puppeteer-core';
const [base, file, idx='0'] = process.argv.slice(2);
const browser = await puppeteer.launch({ executablePath: '/usr/bin/google-chrome', headless: 'new', args: ['--no-sandbox','--disable-gpu'] });
const page = await browser.newPage();
const errs = [];
page.on('pageerror', (e) => errs.push((e.stack||e.message||'').slice(0,200)));
await page.goto(`${base}/kilux-gallery.html#${encodeURIComponent(file)}`, { waitUntil: 'domcontentloaded' });
await new Promise((r) => setTimeout(r, 6000));
const out = await page.evaluate(async (i) => {
  const btn = document.getElementById('files').querySelector('button[aria-current="true"]');
  const label = (btn?.textContent ?? '').replace(' / ', ' · ');
  const cases = window.__KILUX_CASES_FOR__(label);
  const before = document.body.querySelectorAll('*').length;
  await window.__KILUX_RUN__(label, cases[Number(i)]);
  const immediate = document.body.querySelectorAll('*').length;
  await new Promise((r) => setTimeout(r, 600));
  return {
    label, name: cases[Number(i)], before, immediate,
    after: document.body.querySelectorAll('*').length,
    composer: document.querySelectorAll('[data-composer-input]').length,
    atoms: document.querySelectorAll('[data-phase]').length,
  };
}, idx);
console.log(JSON.stringify({ ...out, errs: errs.slice(0,2) }, null, 1));
await browser.close();
