// Run every registered case of every copied DSH spec and record what it mounted.
// Usage: node full-audit.mjs <baseUrl> <outDir> [shotDir]
import puppeteer from 'puppeteer-core';
import { mkdirSync, writeFileSync, appendFileSync } from 'node:fs';

const [base, outDir, shotDir] = process.argv.slice(2);
mkdirSync(outDir, { recursive: true });
if (shotDir) mkdirSync(shotDir, { recursive: true });
const jsonl = `${outDir}/cases.jsonl`;
writeFileSync(jsonl, '');

const browser = await puppeteer.launch({
  executablePath: '/usr/bin/google-chrome', headless: 'new',
  args: ['--no-sandbox', '--disable-gpu', '--disable-dev-shm-usage', '--js-flags=--max-old-space-size=4096'],
});
const page = await browser.newPage();
await page.setViewport({ width: 1100, height: 820, deviceScaleFactor: 2 });
const pageErrors = [];
page.on('pageerror', (e) => pageErrors.push(e.message));

async function open() {
  await page.goto(`${base}/kilux-gallery.html`, { waitUntil: 'networkidle2', timeout: 120000 });
  await page.waitForFunction(() => document.querySelectorAll('#files button').length > 0, { timeout: 60000 });
}
await open();

const files = await page.evaluate(() => [...document.querySelectorAll('#files button')].map((b) => b.dataset.file));
let done = 0, rendered = 0, empty = 0, failed = 0;
const perFile = [];

for (const file of files) {
  const label = file.replace('./copies/', '').replace('/tests/', ' · ').replace('.client.spec.tsx', '');
  let cases = [];
  try {
    await page.evaluate((f) => window.__KILUX_LOAD__(f), file);
    cases = await page.evaluate((l) => window.__KILUX_CASES_FOR__(l), label);
  } catch {
    await open();
    failed += 1;
    perFile.push({ label, cases: 0, rendered: 0, note: 'import failed' });
    continue;
  }
  let best = { nodes: 0, name: null };
  let fileRendered = 0;
  for (const name of cases) {
    let nodes = 0, text = '', error = null;
    try {
      const out = await page.evaluate(async (l, n) => {
        const result = await window.__KILUX_RUN__(l, n);
        const stage = document.getElementById('stage');
        const box = document.getElementById('error');
        return { nodes: result?.nodes ?? 0, text: stage.innerText.slice(0, 160), error: box.hidden ? null : box.textContent.slice(0, 300) };
      }, label, name);
      nodes = out.nodes; text = out.text; error = out.error;
    } catch (e) {
      error = `eval: ${e.message.slice(0, 120)}`;
      await open();
      await page.evaluate((f) => window.__KILUX_LOAD__(f), file).catch(() => {});
    }
    appendFileSync(jsonl, `${JSON.stringify({ label, name, nodes, text, error })}\n`);
    done += 1;
    if (nodes > 20) { rendered += 1; fileRendered += 1; } else empty += 1;
    if (nodes > best.nodes) best = { nodes, name };
  }
  if (shotDir && best.name !== null && best.nodes > 40) {
    try {
      await page.evaluate(async (l, n) => { await window.__KILUX_RUN__(l, n); }, label, best.name);
      await page.evaluate(() => {
        document.getElementById('files').style.display = 'none';
        document.getElementById('cases').style.display = 'none';
        document.getElementById('shell').style.gridTemplateColumns = '1fr';
        document.getElementById('stage').style.padding = '16px';
      });
      await page.screenshot({ path: `${shotDir}/${label.replace(/[^\w.-]+/g, '_')}.png`, fullPage: true });
    } catch { /* screenshot is best-effort */ }
  }
  perFile.push({ label, cases: cases.length, rendered: fileRendered, best: best.name, nodes: best.nodes });
  process.stderr.write(`[${files.indexOf(file) + 1}/${files.length}] ${label}  ${fileRendered}/${cases.length}  (total ${rendered} rendered / ${done})\n`);
}
writeFileSync(`${outDir}/per-file.json`, JSON.stringify(perFile, null, 1));
console.log(JSON.stringify({ cases: done, rendered, empty, failed, files: files.length }));
await browser.close();
