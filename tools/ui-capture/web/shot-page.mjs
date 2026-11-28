// Screenshot the gallery as a user sees it on first open.
import puppeteer from 'puppeteer-core';
const [base, out, width = '1650', height = '1000'] = process.argv.slice(2);
const browser = await puppeteer.launch({ executablePath: '/usr/bin/google-chrome', headless: 'new', args: ['--no-sandbox','--disable-gpu','--disable-dev-shm-usage'] });
const page = await browser.newPage();
await page.setViewport({ width: Number(width), height: Number(height), deviceScaleFactor: 1 });
const errors = [];
page.on('pageerror', (e) => errors.push(e.message));
await page.goto(`${base}/kilux-gallery.html`, { waitUntil: 'networkidle2', timeout: 90000 });
await new Promise((r) => setTimeout(r, 8000));
await page.screenshot({ path: out });
const info = await page.evaluate(() => ({
  files: document.querySelectorAll('#files button').length,
  cases: document.querySelectorAll('#cases button').length,
  nodes: document.getElementById('stage').querySelectorAll('*').length,
  status: document.getElementById('status').textContent,
  error: document.getElementById('error').hidden ? null : document.getElementById('error').textContent.slice(0, 200),
}));
console.log(JSON.stringify({ ...info, errors: errors.slice(0, 3) }, null, 1));
await browser.close();
