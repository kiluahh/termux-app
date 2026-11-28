import puppeteer from 'puppeteer-core';
const [base, out] = process.argv.slice(2);
const browser = await puppeteer.launch({ executablePath: '/usr/bin/google-chrome', headless: 'new', args: ['--no-sandbox','--disable-gpu','--disable-dev-shm-usage'] });
const page = await browser.newPage();
await page.setViewport({ width: 430, height: 900, deviceScaleFactor: 2 });
await page.goto(`${base}/kilux-app.html`, { waitUntil: 'networkidle2' });
await new Promise((r) => setTimeout(r, 2500));
await page.click('[data-composer-input]');
await page.type('[data-composer-input]', '看看当前目录');
await page.keyboard.press('Enter');
await new Promise((r) => setTimeout(r, 5000));
const step1 = await page.evaluate(() => {
  const hit = [...document.querySelectorAll('button, [role="button"]')].find((n) => (n.innerText || '').includes('已完成'));
  hit?.click();
  return hit !== undefined;
});
await new Promise((r) => setTimeout(r, 800));
const step2 = await page.evaluate(() => {
  const rows = [...document.querySelectorAll('[class*="row"]')];
  const hit = rows.find((n) => (n.innerText || '').includes('bash'));
  hit?.click();
  return hit !== undefined;
});
await new Promise((r) => setTimeout(r, 800));
const text = await page.evaluate(() => document.getElementById('chat').innerText.slice(0, 900));
console.log('group:', step1, 'row:', step2);
console.log(text);
await page.screenshot({ path: out });
await browser.close();
