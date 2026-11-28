// Import every copied DSH spec through the gallery and report per-file cases.
// Usage: node spec-audit2.mjs <baseUrl> <outJson> [runCases] [maxPerFile]
import puppeteer from 'puppeteer-core';
import { writeFileSync } from 'node:fs';

const [base, out, runCases = 'false', maxPerFile = '4'] = process.argv.slice(2);
const browser = await puppeteer.launch({
  executablePath: '/usr/bin/google-chrome', headless: 'new',
  args: ['--no-sandbox', '--disable-gpu', '--disable-dev-shm-usage'],
});
const page = await browser.newPage();
await page.setViewport({ width: 1400, height: 900 });
const pageErrors = [];
page.on('pageerror', (e) => pageErrors.push(e.message));

async function open() {
  await page.goto(`${base}/kilux-gallery.html`, { waitUntil: 'networkidle2', timeout: 90000 });
  await page.waitForFunction(() => document.querySelectorAll('#files button').length > 0, { timeout: 30000 });
}
await open();

const files = await page.evaluate(() => [...document.querySelectorAll('#files button')].map((b) => b.dataset.file));
const results = [];
for (const file of files) {
  const label = file.replace('./copies/', '').replace('/tests/', ' · ').replace('.client.spec.tsx', '');
  const mark = pageErrors.length;
  let cases = [];
  let error = null;
  try {
    await page.evaluate((target) => window.__KILUX_LOAD__(target), file);
    await new Promise((r) => setTimeout(r, 120));
    cases = await page.evaluate((l) => window.__KILUX_CASES_FOR__(l), label);
    error = await page.evaluate(() => (document.getElementById('error').hidden ? null : document.getElementById('error').textContent.slice(0, 240)));
  } catch (e) {
    error = `navigation: ${e.message}`;
    await open();
  }
  const ran = [];
  if (runCases === 'true' && cases.length > 0) {
    for (const name of cases.slice(0, Number(maxPerFile))) {
      try {
        const nodes = await page.evaluate(async (l, n) => (await window.__KILUX_RUN__(l, n))?.nodes ?? 0, label, name);
        ran.push({ name, nodes });
      } catch (e) {
        ran.push({ name, nodes: -1, error: e.message.slice(0, 80) });
        await open();
      }
    }
  }
  results.push({ file, label, cases: cases.length, error, errors: pageErrors.slice(mark, mark + 2), ran });
  if (results.length % 40 === 0) process.stderr.write(`  ${results.length}/${files.length}\n`);
}
writeFileSync(out, JSON.stringify({ total: results.length, results }, null, 1));
console.log(JSON.stringify({ total: results.length, imported: results.filter((r) => r.error === null).length, cases: results.reduce((n, r) => n + r.cases, 0) }));
await browser.close();
