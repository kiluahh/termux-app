import puppeteer from 'puppeteer-core';
const [base] = process.argv.slice(2);
const browser = await puppeteer.launch({ executablePath: '/usr/bin/google-chrome', headless: 'new', args: ['--no-sandbox','--disable-gpu','--disable-dev-shm-usage'] });
const page = await browser.newPage();
await page.setViewport({ width: 430, height: 900, deviceScaleFactor: 2 });
const logs = [];
page.on('pageerror', (e) => logs.push('pageerror: ' + String(e).slice(0, 300)));
page.on('console', (m) => { if (m.type() === 'error') logs.push('console: ' + m.text().slice(0, 200)); });
await page.goto(`${base}/kilux-app.html`, { waitUntil: 'networkidle2' });
await new Promise((r) => setTimeout(r, 2500));
await page.click('[data-composer-input]');
await page.type('[data-composer-input]', '看看当前目录');
await page.keyboard.press('Enter');
for (let i = 0; i < 15; i += 1) {
  await new Promise((r) => setTimeout(r, 700));
  const done = await page.evaluate(() => {
    const hit = [...document.getElementById('approvals').querySelectorAll('button')].find((b) => b.innerText.includes('允许一次'));
    if (!hit) return false; hit.click(); return true;
  });
  if (done) break;
}
await new Promise((r) => setTimeout(r, 4000));
console.log('meter html:', await page.evaluate(() => document.getElementById('meter').innerHTML.slice(0, 300)));
console.log('errors:', logs.slice(0, 5));
await browser.close();
