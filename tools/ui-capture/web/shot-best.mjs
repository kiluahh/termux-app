// For each spec file, run cases until one mounts a real tree, then screenshot it
// with the gallery chrome hidden.
// Usage: node shot-best.mjs <baseUrl> <outDir> <file> [maxCases]
import puppeteer from 'puppeteer-core';
import { mkdirSync } from 'node:fs';

const [base, outDir, file, maxCases = '40'] = process.argv.slice(2);
mkdirSync(outDir, { recursive: true });
const browser = await puppeteer.launch({
  executablePath: '/usr/bin/google-chrome', headless: 'new',
  args: ['--no-sandbox', '--disable-gpu', '--disable-dev-shm-usage'],
});
const page = await browser.newPage();
await page.setViewport({ width: 900, height: 760, deviceScaleFactor: 2 });
await page.goto(`${base}/kilux-gallery.html`, { waitUntil: 'networkidle2', timeout: 90000 });
await page.waitForFunction(() => document.querySelectorAll('#files button').length > 0, { timeout: 30000 });
const label = file.replace('./copies/', '').replace('/tests/', ' · ').replace('.client.spec.tsx', '');
await page.evaluate((f) => window.__KILUX_LOAD__(f), file);
const cases = await page.evaluate((l) => window.__KILUX_CASES_FOR__(l), label);

const best = [];
for (let i = 0; i < Math.min(cases.length, Number(maxCases)); i += 1) {
  const nodes = await page.evaluate(async (l, n) => (await window.__KILUX_RUN__(l, n)).nodes, label, cases[i]);
  best.push({ i, name: cases[i], nodes });
}
best.sort((a, b) => b.nodes - a.nodes);
const top = best[0];
console.log(best.slice(0, 5).map((b) => `${b.nodes}\t${b.name.slice(0, 70)}`).join('\n'));
if (top !== undefined && top.nodes > 20) {
  await page.evaluate(async (l, n) => { await window.__KILUX_RUN__(l, n); }, label, top.name);
  await page.evaluate(() => {
    document.getElementById('files').style.display = 'none';
    document.getElementById('cases').style.display = 'none';
    document.getElementById('shell').style.gridTemplateColumns = '1fr';
    document.getElementById('stage').style.padding = '16px';
  });
  await new Promise((r) => setTimeout(r, 600));
  const slug = label.replace(/[^\w.-]+/g, '_');
  await page.screenshot({ path: `${outDir}/${slug}__best.png`, fullPage: true });
  console.log(`saved ${slug}__best.png (${top.nodes} nodes)`);
}
await browser.close();
