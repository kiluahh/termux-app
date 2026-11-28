import puppeteer from 'puppeteer-core';
const [base] = process.argv.slice(2);
const browser = await puppeteer.launch({ executablePath: '/usr/bin/google-chrome', headless: 'new', args: ['--no-sandbox','--disable-gpu','--disable-dev-shm-usage'] });
const page = await browser.newPage();
await page.setViewport({ width: 430, height: 900, deviceScaleFactor: 2 });
const logs = [];
page.on('pageerror', (e) => logs.push('pageerror: ' + String(e).slice(0, 400)));
page.on('console', (m) => logs.push(m.type() + ': ' + m.text().slice(0, 300)));
await page.goto(`${base}/kilux-app.html`, { waitUntil: 'networkidle2' });
await new Promise((r) => setTimeout(r, 3000));
console.log('boot-error:', await page.evaluate(() => {
  const el = document.getElementById('boot-error');
  return el.hidden ? '(hidden)' : el.textContent.slice(0, 300);
}));
console.log('composer html:', await page.evaluate(() => (document.getElementById('composer').innerHTML || '').slice(0, 300)));
console.log(logs.slice(0, 8).join('\n'));
await browser.close();
