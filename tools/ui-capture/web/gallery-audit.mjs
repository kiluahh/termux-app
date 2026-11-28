// Mount every copied DSH bench in the gallery and report what renders.
// Usage: node gallery-audit.mjs <baseUrl> [shotDir]
import puppeteer from 'puppeteer-core';
import { mkdirSync } from 'node:fs';

const [base, shotDir] = process.argv.slice(2);
const browser = await puppeteer.launch({
  executablePath: '/usr/bin/google-chrome', headless: 'new',
  args: ['--no-sandbox', '--disable-gpu', '--disable-dev-shm-usage'],
});
const page = await browser.newPage();
await page.setViewport({ width: 1280, height: 900, deviceScaleFactor: 1 });
const errors = [];
page.on('pageerror', (e) => errors.push(e.message));
page.on('console', (m) => { if (m.type() === 'error') errors.push(m.text()); });
await page.goto(`${base}/kilux-gallery.html`, { waitUntil: 'networkidle2', timeout: 60000 });
await new Promise((r) => setTimeout(r, 2500));

const ids = await page.evaluate(() => [...document.querySelectorAll('#list button')].map((b) => b.dataset.id));
const rows = [];
for (const id of ids) {
  const beforeErr = errors.length;
  await page.evaluate((target) => {
    const btn = [...document.querySelectorAll('#list button')].find((b) => b.dataset.id === target);
    btn?.click();
  }, id);
  await new Promise((r) => setTimeout(r, 700));
  const info = await page.evaluate(() => {
    const stage = document.getElementById('stage');
    const error = document.getElementById('error');
    return {
      nodes: stage ? stage.querySelectorAll('*').length : 0,
      html: stage ? stage.innerHTML.slice(0, 200) : '',
      text: stage ? stage.innerText.slice(0, 120) : '',
      error: error && !error.hidden ? error.textContent.slice(0, 300) : null,
    };
  });
  const fresh = errors.slice(beforeErr).slice(0, 2);
  rows.push({ id, ...info, errors: fresh });
  if (shotDir) {
    mkdirSync(shotDir, { recursive: true });
    await page.screenshot({ path: `${shotDir}/${id.replace(/\//g, '__')}.png` });
  }
}
console.log(JSON.stringify(rows, null, 1));
await browser.close();
