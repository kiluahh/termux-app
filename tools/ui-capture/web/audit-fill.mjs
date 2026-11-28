// One of N parallel audit workers: takes every WORKERS-th file, runs all cases.
// Usage: node audit-worker.mjs <baseUrl> <outDir> <shotDir|-> <index> <workers>
import puppeteer from 'puppeteer-core';
import { mkdirSync, readFileSync, writeFileSync, appendFileSync } from 'node:fs';

const [base, outDir, shotDir, indexArg, workersArg] = process.argv.slice(2);
const index = Number(indexArg);
const workers = Number(workersArg);
mkdirSync(outDir, { recursive: true });
if (shotDir !== '-' && shotDir !== undefined) mkdirSync(shotDir, { recursive: true });
const jsonl = `${outDir}/cases-${index}.jsonl`;
writeFileSync(jsonl, '');

const browser = await puppeteer.launch({
  executablePath: '/usr/bin/google-chrome', headless: 'new',
  args: ['--no-sandbox', '--disable-gpu', '--disable-dev-shm-usage'],
});
let page = await freshPage();

/** A case that blocks the JS thread never rejects; replace the page instead. */
async function freshPage() {
  const created = await browser.newPage();
  created.setDefaultTimeout(10000);
  created.setDefaultNavigationTimeout(60000);
  await created.setViewport({ width: 1100, height: 820, deviceScaleFactor: 2 });
  created.on('pageerror', () => {});
  return created;
}

async function recycle() {
  try { await page.close(); } catch { /* already gone */ }
  page = await freshPage();
  await open();
}

/** Run `work` but give up (and recycle the page) after `ms`. */
async function guarded(work, ms) {
  let timer;
  const watchdog = new Promise((_, reject) => {
    timer = setTimeout(() => reject(new Error('watchdog')), ms);
  });
  try {
    return await Promise.race([work(), watchdog]);
  } finally {
    clearTimeout(timer);
  }
}

async function open() {
  await page.goto(`${base}/kilux-gallery.html`, { waitUntil: 'domcontentloaded', timeout: 120000 });
  await page.waitForFunction(() => document.querySelectorAll('#files button').length > 0, { timeout: 60000 });
}
await open();

const all = await page.evaluate(() => [...document.querySelectorAll('#files button')].map((b) => b.dataset.file));
const wanted = new Set(readFileSync(process.env.FILL_LIST, 'utf8').split('\n').map((line) => line.trim()).filter(Boolean));
const mine = all.filter((file) => wanted.has(file.replace('./copies/', '').replace('/tests/', ' · ').replace('.client.spec.tsx', '')));
let done = 0;

let sinceReload = 0
for (const file of mine) {
  const label = file.replace('./copies/', '').replace('/tests/', ' · ').replace('.client.spec.tsx', '');
  // Keeping every spec alive runs the page out of heap; start clean regularly.
  if (sinceReload >= 10) {
    await open();
    sinceReload = 0;
  }
  sinceReload += 1;
  let cases = [];
  const load = async () => guarded(async () => {
    await page.evaluate((f) => window.__KILUX_LOAD__(f), file);
    return page.evaluate((l) => window.__KILUX_CASES_FOR__(l), label);
  }, 90000);
  try {
    cases = await load();
  } catch {
    await recycle();
    try {
      cases = await load();
    } catch {
      appendFileSync(jsonl, `${JSON.stringify({ label, name: '<import>', nodes: -1, text: '', error: 'import failed' })}\n`);
      continue;
    }
  }
  let best = { nodes: 0, name: null };
  let rendered = 0;
  for (const name of cases.slice(0, 60)) {
    let row;
    try {
      row = await guarded(() => page.evaluate(async (l, n) => {
        const result = await window.__KILUX_RUN__(l, n);
        const stage = document.getElementById('stage');
        const box = document.getElementById('error');
        return { nodes: result?.nodes ?? 0, text: stage.innerText.slice(0, 160), error: box.hidden ? null : box.textContent.slice(0, 300) };
      }, label, name), 30000);
    } catch (e) {
      row = { nodes: -1, text: '', error: `eval: ${e.message.slice(0, 120)}` };
      await recycle();
      await page.evaluate((f) => window.__KILUX_LOAD__(f), file).catch(() => {});
    }
    appendFileSync(jsonl, `${JSON.stringify({ label, name, ...row })}\n`);
    done += 1;
    if (row.nodes > 20) rendered += 1;
    if (row.nodes > best.nodes) best = { nodes: row.nodes, name };
  }
  if (shotDir !== '-' && shotDir !== undefined && best.name !== null && best.nodes > 40) {
    try {
      await page.evaluate(async (l, n) => { await window.__KILUX_RUN__(l, n); }, label, best.name);
      await page.evaluate(() => {
        document.getElementById('files').style.display = 'none';
        document.getElementById('cases').style.display = 'none';
        document.getElementById('shell').style.gridTemplateColumns = '1fr';
        document.getElementById('stage').style.padding = '16px';
      });
      await page.screenshot({ path: `${shotDir}/${label.replace(/[^\w.-]+/g, '_')}.png`, fullPage: true });
    } catch { /* best effort */ }
  }
  process.stderr.write(`w${index} ${label}  ${rendered}/${cases.length}  (${done})\n`);
}
await browser.close();
