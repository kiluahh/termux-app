// Boot the wired Kilux page, send one message, and screenshot the result.
import puppeteer from 'puppeteer-core';
const [base, out] = process.argv.slice(2);
const browser = await puppeteer.launch({
  executablePath: '/usr/bin/google-chrome', headless: 'new',
  args: ['--no-sandbox', '--disable-gpu', '--disable-dev-shm-usage'],
});
const page = await browser.newPage();
await page.setViewport({ width: 430, height: 900, deviceScaleFactor: 2 });
const logs = [];
page.on('console', (m) => { if (m.type() === 'error' || m.type() === 'warning') logs.push(`${m.type()}: ${m.text().slice(0, 200)}`); });
page.on('pageerror', (e) => logs.push(`pageerror: ${e.message} ${(e.stack || '').split('\n')[1] ?? ''}`));
await page.goto(`${base}/kilux-app.html`, { waitUntil: 'networkidle2', timeout: 60000 });
await new Promise((r) => setTimeout(r, 3000));
const boot = await page.evaluate(() => ({
  composer: document.querySelector('[data-composer-input]') !== null,
  error: (() => { const el = document.getElementById('boot-error'); return el.hidden ? null : el.textContent.slice(0, 300); })(),
  chat: document.getElementById('chat').innerText.slice(0, 200),
}));
console.log('boot:', JSON.stringify(boot));
if (boot.composer) {
  await page.click('[data-composer-input]');
  await page.type('[data-composer-input]', '看看当前目录');
  await page.keyboard.press('Enter');
  await new Promise((r) => setTimeout(r, 6000));
  const after = await page.evaluate(() => ({
    chat: document.getElementById('chat').innerText.slice(0, 600),
    html: document.getElementById('chat').innerHTML.slice(0, 200),
  }));
  console.log('after:', JSON.stringify(after, null, 1));
  await page.screenshot({ path: out, fullPage: false });
}
console.log('logs:', logs.slice(0, 8).join('\n'));
await browser.close();
