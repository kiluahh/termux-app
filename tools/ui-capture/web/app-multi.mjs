import puppeteer from 'puppeteer-core';
const [base, out] = process.argv.slice(2);
const browser = await puppeteer.launch({ executablePath: '/usr/bin/google-chrome', headless: 'new', args: ['--no-sandbox','--disable-gpu','--disable-dev-shm-usage'] });
const page = await browser.newPage();
await page.setViewport({ width: 430, height: 900, deviceScaleFactor: 2 });
const logs = [];
page.on('pageerror', (e) => logs.push(e.message.slice(0, 120)));
await page.goto(`${base}/kilux-app.html`, { waitUntil: 'networkidle2' });
await new Promise((r) => setTimeout(r, 2500));
for (const text of ['看看当前目录', '再执行 pwd']) {
  await page.click('[data-composer-input]');
  await page.type('[data-composer-input]', text);
  await page.keyboard.press('Enter');
  await new Promise((r) => setTimeout(r, 5000));
}
const info = await page.evaluate(() => ({
  text: document.getElementById('chat').innerText.slice(0, 1200),
  userBubbles: document.querySelectorAll('[class*="bubble"], [class*="user"]').length,
  groups: [...document.querySelectorAll('button')].filter((b) => (b.innerText || '').includes('已完成')).length,
}));
console.log(JSON.stringify(info, null, 1));
console.log('errors:', logs.slice(0, 3).join(' | '));
await page.screenshot({ path: out });
await browser.close();
