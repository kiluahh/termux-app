// Plain screenshot, no dialog dismissal.
// Usage: node shot3.mjs <url> <out.png> [width] [height] [waitMs]
import puppeteer from 'puppeteer-core';
const [url, out, width = '430', height = '900', wait = '4000'] = process.argv.slice(2);
const browser = await puppeteer.launch({
  executablePath: '/usr/bin/google-chrome', headless: 'new',
  args: ['--no-sandbox', '--disable-gpu', '--disable-dev-shm-usage'],
});
const page = await browser.newPage();
await page.setViewport({ width: Number(width), height: Number(height), deviceScaleFactor: 2 });
await page.goto(url, { waitUntil: 'networkidle2', timeout: 60000 });
await new Promise((r) => setTimeout(r, Number(wait)));
await page.screenshot({ path: out, fullPage: true });
await browser.close();
console.log('saved', out);
