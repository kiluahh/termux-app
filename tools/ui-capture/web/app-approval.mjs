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

// 1. switch to read-only through DSH's popup
const box = await page.evaluate(() => {
  const hit = [...document.querySelectorAll('button')].find((n) => (n.getAttribute('aria-label') || '').includes('访问模式'));
  return hit.getBoundingClientRect().toJSON();
});
await page.mouse.click(box.x + 10, box.y + 10);
await new Promise((r) => setTimeout(r, 500));
await page.evaluate(() => {
  const hit = [...document.querySelectorAll('[role="menuitem"], [data-menu-item]')].find((n) => n.innerText.includes('仅可查看'));
  hit.click();
});
await new Promise((r) => setTimeout(r, 900));
console.log('mode:', await page.evaluate(() => {
  const hit = [...document.querySelectorAll('button')].find((n) => (n.getAttribute('aria-label') || '').includes('访问模式'));
  return hit.getAttribute('aria-label');
}));

// 2. ask for a write; the sandbox should stop at the approval card
await page.click('[data-composer-input]');
await page.type('[data-composer-input]', '写文件');
await page.keyboard.press('Enter');
await new Promise((r) => setTimeout(r, 3000));
const card = await page.evaluate(() => {
  const host = document.getElementById('approvals');
  return { text: host.innerText.replace(/\s+/g, ' ').trim(), buttons: [...host.querySelectorAll('button')].map((b) => b.innerText.trim()) };
});
console.log('approval card:', JSON.stringify(card));
await page.screenshot({ path: out.replace('.png', '-card.png') });

const clicked = await page.evaluate(() => {
  const host = document.getElementById('approvals');
  const hit = [...host.querySelectorAll('button')].find((b) => b.innerText.includes('允许一次'));
  if (!hit) return false;
  hit.click();
  return true;
});
console.log('clicked allow:', clicked);
await new Promise((r) => setTimeout(r, 3000));
console.log('card after:', await page.evaluate(() => document.getElementById('approvals').innerText.trim()));
console.log('--- transcript ---');
console.log(await page.evaluate(() => document.getElementById('chat').innerText.slice(0, 800)));
await page.screenshot({ path: out });
console.log('errors:', errors.slice(0, 5));
await browser.close();
