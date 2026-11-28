import puppeteer from 'puppeteer-core';
const [base, out] = process.argv.slice(2);
const browser = await puppeteer.launch({ executablePath: '/usr/bin/google-chrome', headless: 'new', args: ['--no-sandbox','--disable-gpu','--disable-dev-shm-usage'] });
const page = await browser.newPage();
await page.setViewport({ width: 430, height: 900, deviceScaleFactor: 2 });
const errors = [];
page.on('pageerror', (e) => errors.push('pageerror: ' + String(e)));
page.on('response', (r) => { if (r.status() >= 400 && !r.url().includes('favicon')) errors.push(r.status() + ' ' + r.url()); });
await page.goto(`${base}/kilux-app.html`, { waitUntil: 'networkidle2' });
await new Promise((r) => setTimeout(r, 2500));

const triggerBox = await page.evaluate(() => {
  const hit = [...document.querySelectorAll('button')].find((n) => (n.getAttribute('aria-label') || '').includes('访问模式'));
  const box = hit.getBoundingClientRect().toJSON();
  return box;
});
await page.mouse.click(triggerBox.x + 10, triggerBox.y + 10);
await new Promise((r) => setTimeout(r, 600));
const menu = await page.evaluate(() => {
  const items = [...document.querySelectorAll('[role="menuitem"], [data-menu-item]')].map((n) => n.innerText.trim());
  return { items, body: document.body.innerText.slice(-400) };
});
console.log('menu items:', JSON.stringify(menu.items));
await page.screenshot({ path: out.replace('.png', '-menu.png') });
const picked = await page.evaluate(() => {
  const hit = [...document.querySelectorAll('[role="menuitem"], [data-menu-item]')].find((n) => n.innerText.includes('仅可查看'));
  if (!hit) return false;
  hit.click();
  return true;
});
console.log('picked read-only:', picked);
await new Promise((r) => setTimeout(r, 1200));
console.log('trigger now:', await page.evaluate(() => {
  const hit = [...document.querySelectorAll('button')].find((n) => (n.getAttribute('aria-label') || '').includes('访问模式'));
  return hit ? hit.getAttribute('aria-label') : null;
}));
await page.screenshot({ path: out });
console.log('errors:', errors.slice(0, 5));
await browser.close();
