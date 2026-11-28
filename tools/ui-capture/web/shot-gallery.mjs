// Mount chosen copied specs and screenshot the rendered surface.
// Usage: node shot-gallery.mjs <baseUrl> <outDir> <file> <caseIndex...> [--] ...
import puppeteer from 'puppeteer-core';
import { mkdirSync } from 'node:fs';

const [base, outDir, ...rest] = process.argv.slice(2);
const targets = [];
for (const arg of rest) {
  const [file, index] = arg.split('|');
  targets.push({ file, index: Number(index ?? 0) });
}
mkdirSync(outDir, { recursive: true });
const browser = await puppeteer.launch({
  executablePath: '/usr/bin/google-chrome', headless: 'new',
  args: ['--no-sandbox', '--disable-gpu', '--disable-dev-shm-usage'],
});
const page = await browser.newPage();
await page.setViewport({ width: 1100, height: 820, deviceScaleFactor: 2 });
await page.goto(`${base}/kilux-gallery.html`, { waitUntil: 'networkidle2', timeout: 90000 });
await page.waitForFunction(() => document.querySelectorAll('#files button').length > 0, { timeout: 30000 });

for (const { file, index } of targets) {
  const label = file.replace('./copies/', '').replace('/tests/', ' · ').replace('.client.spec.tsx', '');
  await page.evaluate((f) => window.__KILUX_LOAD__(f), file);
  const cases = await page.evaluate((l) => window.__KILUX_CASES_FOR__(l), label);
  const name = cases[index];
  if (name === undefined) { console.log('no case', file, index, cases.length); continue; }
  const nodes = await page.evaluate(async (l, n) => (await window.__KILUX_RUN__(l, n)).nodes, label, name);
  const slug = `${label.replace(/[^\w.-]+/g, '_')}__${index}`;
  await page.screenshot({ path: `${outDir}/${slug}.png` });
  console.log(`${nodes.toString().padStart(5)} nodes  ${slug}  «${name.slice(0, 60)}»`);
}
await browser.close();
