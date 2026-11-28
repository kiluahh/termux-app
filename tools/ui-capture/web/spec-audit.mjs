// Import every copied DSH spec file in the gallery and report case counts.
// Usage: node spec-audit.mjs <baseUrl> [runCases] [maxCasesPerFile]
import puppeteer from 'puppeteer-core';

const [base, runCases = 'false', maxPerFile = '6'] = process.argv.slice(2);
const browser = await puppeteer.launch({
  executablePath: '/usr/bin/google-chrome', headless: 'new',
  args: ['--no-sandbox', '--disable-gpu', '--disable-dev-shm-usage'],
});
const page = await browser.newPage();
await page.setViewport({ width: 1400, height: 900 });
const pageErrors = [];
page.on('pageerror', (e) => pageErrors.push(e.message));
await page.goto(`${base}/kilux-gallery.html`, { waitUntil: 'networkidle2', timeout: 90000 });
await new Promise((r) => setTimeout(r, 2000));

const files = await page.evaluate(() => [...document.querySelectorAll('#files button')].map((b) => b.dataset.file));
const results = [];
for (const file of files) {
  const mark = pageErrors.length;
  await page.evaluate((target) => {
    [...document.querySelectorAll('#files button')].find((b) => b.dataset.file === target)?.click();
  }, file);
  await page.waitForFunction(() => document.querySelectorAll('#cases button').length > 0 || !document.getElementById('error').hidden, { timeout: 20000 }).catch(() => {});
  const info = await page.evaluate(() => ({
    cases: [...document.querySelectorAll('#cases button')].map((b) => b.dataset.name),
    error: document.getElementById('error').hidden ? null : document.getElementById('error').textContent.slice(0, 200),
  }));
  const ran = [];
  if (runCases === 'true' && info.cases.length > 0) {
    for (const name of info.cases.slice(0, Number(maxPerFile))) {
      const nodes = await page.evaluate(async (suite, testName) => {
        const result = await window.__KILUX_RUN__(suite, testName);
        return result?.nodes ?? 0;
      }, file, name);
      ran.push({ name, nodes });
    }
  }
  results.push({ file, imported: info.error === null, cases: info.cases.length, error: info.error, errors: pageErrors.slice(mark, mark + 2), ran });
}
console.log(JSON.stringify({ total: results.length, results }, null, 1));
await browser.close();
