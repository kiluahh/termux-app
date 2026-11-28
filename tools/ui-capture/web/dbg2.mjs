import puppeteer from 'puppeteer-core';
const [base, file] = process.argv.slice(2);
const browser = await puppeteer.launch({ executablePath: '/usr/bin/google-chrome', headless: 'new', args: ['--no-sandbox','--disable-gpu'] });
const page = await browser.newPage();
await page.goto(`${base}/kilux-gallery.html`, { waitUntil: 'domcontentloaded' });
await page.waitForFunction(() => document.querySelectorAll('#files button').length > 0, { timeout: 60000 });
const label = file.replace('./copies/', '').replace('/tests/', ' · ').replace('.client.spec.tsx', '');
const out = await page.evaluate(async (f, l) => {
  await window.__KILUX_LOAD__(f);
  const all = window.__KILUX_CASES__();
  const filtered = all.filter((c) => c.suite.startsWith(l));
  const counts = {};
  for (const c of all) { const k = c.suite.split(' › ')[0]; counts[k] = (counts[k] || 0) + 1 }
  return { f, l, total: all.length, filtered: filtered.length, counts };
}, file, label);
console.log(JSON.stringify(out, null, 1));
await browser.close();
