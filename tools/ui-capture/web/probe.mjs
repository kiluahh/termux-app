// Probe a page: dump console, page errors, and #root after the app settles.
// Usage: node probe.mjs <url> [waitMs]
import puppeteer from 'puppeteer-core';

const [url, wait = '20000'] = process.argv.slice(2);
const browser = await puppeteer.launch({
  executablePath: '/usr/bin/google-chrome',
  headless: 'new',
  args: ['--no-sandbox', '--disable-gpu', '--disable-dev-shm-usage'],
});
const page = await browser.newPage();
await page.setViewport({ width: 430, height: 900, deviceScaleFactor: 2 });
const logs = [];
page.on('console', (m) => logs.push(`[${m.type()}] ${m.text()}`));
page.on('pageerror', (e) => logs.push(`[pageerror] ${e.message} @ ${(e.stack || '').split('\n').slice(0, 4).join(' | ')}`));
page.on('requestfailed', (r) => logs.push(`[requestfailed] ${r.url()} ${r.failure()?.errorText}`));
page.on('response', (r) => { if (r.status() >= 400) logs.push(`[http ${r.status()}] ${r.url()}`); });
await page.goto(url, { waitUntil: 'domcontentloaded', timeout: 90000 });
await new Promise((r) => setTimeout(r, Number(wait)));
const info = await page.evaluate(() => {
  const root = document.getElementById('root');
  return {
    rootChildren: root ? root.children.length : -1,
    rootHtml: root ? root.innerHTML.slice(0, 3000) : null,
    bodyText: document.body.innerText.slice(0, 2000),
    composer: document.querySelector('[data-composer-input]')?.outerHTML.slice(0, 1500) ?? null,
  };
});
console.log(JSON.stringify({ logs: logs.slice(0, 40), ...info }, null, 1));
await browser.close();
