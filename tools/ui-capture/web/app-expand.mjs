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
const clicked = await page.evaluate(() => {
  const nodes = [...document.querySelectorAll('button, [role="button"]')];
  const hit = nodes.find((n) => (n.innerText || '').includes('已完成'));
  if (hit) { hit.click(); return hit.innerText.trim().slice(0, 40); }
  return null;
});
await new Promise((r) => setTimeout(r, 1200));
const text = await page.evaluate(() => document.getElementById('chat').innerText.slice(0, 800));
console.log('clicked:', clicked);
console.log('text:', JSON.stringify(text));
await page.screenshot({ path: out });
await browser.close();
