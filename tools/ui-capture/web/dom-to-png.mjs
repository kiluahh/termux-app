// Screenshot dumped jsdom HTML: wrap each file with the built CSS, then shoot it.
// Usage: node dom-to-png.mjs <domDir> <cssDir> <outDir> [limit]
import puppeteer from 'puppeteer-core';
import { readdirSync, readFileSync, writeFileSync, mkdirSync } from 'node:fs';
import { join, resolve as resolvePath } from 'node:path';

const [domDirArg, cssDirArg, outDirArg, limit = '0'] = process.argv.slice(2);
const domDir = resolvePath(domDirArg);
const cssDir = resolvePath(cssDirArg);
const outDir = resolvePath(outDirArg);
mkdirSync(outDir, { recursive: true });
const css = readdirSync(cssDir).filter((f) => f.endsWith('.css'))
  .map((f) => readFileSync(join(cssDir, f), 'utf8')).join('\n');
const files = readdirSync(domDir).filter((f) => f.endsWith('.html')).sort();
const take = Number(limit) > 0 ? files.slice(0, Number(limit)) : files;

const browser = await puppeteer.launch({
  executablePath: '/usr/bin/google-chrome', headless: 'new',
  args: ['--no-sandbox', '--disable-gpu', '--disable-dev-shm-usage'],
});
const page = await browser.newPage();
await page.setViewport({ width: 900, height: 700, deviceScaleFactor: 2 });
let shot = 0;
for (const file of take) {
  const body = readFileSync(join(domDir, file), 'utf8');
  const wrapped = `<!doctype html><html lang="zh-CN"><head><meta charset="utf-8">
<style>${css}</style>
<style>html,body{margin:0;background:#fff;color:rgb(15,17,21);font-family:system-ui,sans-serif}#kilux-frame{padding:16px}</style>
</head><body><div id="kilux-frame">${body}</div></body></html>`;
  const path = join(outDir, file.replace(/\.html$/, '.wrap.html'));
  writeFileSync(path, wrapped);
  await page.goto(`file://${path}`, { waitUntil: 'load' });
  const png = join(outDir, file.replace(/\.html$/, '.png'));
  await page.screenshot({ path: png, fullPage: true });
  shot += 1;
  if (shot % 50 === 0) process.stderr.write(`  ${shot}/${take.length}\n`);
}
console.log(JSON.stringify({ shots: shot, from: take.length }));
await browser.close();
