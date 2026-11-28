import puppeteer from 'puppeteer-core';
const [base, file] = process.argv.slice(2);
const browser = await puppeteer.launch({ executablePath: '/usr/bin/google-chrome', headless: 'new', args: ['--no-sandbox','--disable-gpu'] });
const page = await browser.newPage();
await page.goto(`${base}/kilux-gallery.html`, { waitUntil: 'domcontentloaded' });
await page.waitForFunction(() => document.querySelectorAll('#files button').length > 0, { timeout: 60000 });
const label = file.replace('./copies/', '').replace('/tests/', ' · ').replace('.client.spec.tsx', '');
const out = await page.evaluate(async (f, l) => {
  await window.__KILUX_LOAD__(f);
  const cases = window.__KILUX_CASES_FOR__(l);
  const first = await window.__KILUX_RUN__(l, cases[0]);
  const immediate = document.getElementById('stage').querySelectorAll('*').length;
  await new Promise((r) => requestAnimationFrame(() => requestAnimationFrame(() => setTimeout(r, 50))));
  const after = document.getElementById('stage').querySelectorAll('*').length;
  return { cases: cases.length, first: cases[0], immediate, after, reported: first.nodes, error: (() => { const e = document.getElementById('error'); return e.hidden ? null : e.textContent.slice(0, 200) })() };
}, file, label);
console.log(JSON.stringify(out, null, 1));
await browser.close();
