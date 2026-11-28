import puppeteer from 'puppeteer-core';
const [base, out] = process.argv.slice(2);
const browser = await puppeteer.launch({ executablePath: '/usr/bin/google-chrome', headless: 'new', args: ['--no-sandbox','--disable-gpu','--disable-dev-shm-usage'] });
const page = await browser.newPage();
await page.setViewport({ width: 430, height: 900, deviceScaleFactor: 2 });
const errors = [];
page.on('pageerror', (e) => errors.push(String(e)));
page.on('console', (m) => { if (m.type() === 'error') errors.push(m.text().slice(0, 200)); });
await page.goto(`${base}/kilux-app.html`, { waitUntil: 'networkidle2' });
await new Promise((r) => setTimeout(r, 2500));

const composer = await page.$('[data-composer-input]');
console.log('composer:', composer !== null);
const permissionTrigger = await page.evaluate(() => {
  const hit = [...document.querySelectorAll('button')].find((n) => (n.getAttribute('aria-label') || '').includes('访问模式'));
  return hit ? { label: hit.innerText, title: hit.getAttribute('title') } : null;
});
console.log('permission trigger:', JSON.stringify(permissionTrigger));

await page.click('[data-composer-input]');
await page.type('[data-composer-input]', '看看当前目录');
await page.keyboard.press('Enter');
await new Promise((r) => setTimeout(r, 4000));
const transcript = await page.evaluate(() => document.getElementById('chat').innerText.slice(0, 700));
console.log('--- transcript ---');
console.log(transcript);
await page.screenshot({ path: out });
console.log('errors:', errors.slice(0, 6));
await browser.close();
