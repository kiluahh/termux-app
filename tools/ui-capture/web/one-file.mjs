import puppeteer from 'puppeteer-core';
const [base, file] = process.argv.slice(2);
const browser = await puppeteer.launch({ executablePath: '/usr/bin/google-chrome', headless: 'new', protocolTimeout: 240000, args: ['--no-sandbox','--disable-gpu','--disable-dev-shm-usage','--js-flags=--max-old-space-size=6144','--disable-features=CalculateNativeWinOcclusion'] });
const page = await browser.newPage();
const errs = [];
page.on('pageerror', (e) => errs.push(((e.stack || e.message) || '').split('\n').slice(0, 4).join(' | ').slice(0, 400)));
await page.goto(`${base}/kilux-gallery.html`, { waitUntil: 'domcontentloaded' });
await page.waitForFunction(() => document.querySelectorAll('#files button').length > 0, { timeout: 60000 });
const label = file.replace('./copies/', '').replace('/tests/', ' · ').replace('.client.spec.tsx', '');
const out = await page.evaluate(async (f, l) => {
  try { await window.__KILUX_LOAD__(f) } catch (e) { return { error: String(e).slice(0, 200) } }
  const cases = window.__KILUX_CASES_FOR__(l);
  return { cases: cases.length, example: cases.slice(0, 3) };
}, file, label);
console.log(JSON.stringify({ label, ...out, errs }, null, 1));
await browser.close();
