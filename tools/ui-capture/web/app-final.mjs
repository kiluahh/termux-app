import puppeteer from 'puppeteer-core';
const [base, outDir] = process.argv.slice(2);
const browser = await puppeteer.launch({ executablePath: '/usr/bin/google-chrome', headless: 'new', args: ['--no-sandbox','--disable-gpu','--disable-dev-shm-usage'] });
const page = await browser.newPage();
await page.setViewport({ width: 430, height: 900, deviceScaleFactor: 2 });
const errors = [];
page.on('pageerror', (e) => errors.push(String(e)));
page.on('response', (r) => { if (r.status() >= 400 && !r.url().includes('favicon')) errors.push(r.status() + ' ' + r.url()); });
await page.goto(`${base}/kilux-app.html`, { waitUntil: 'networkidle2' });
await new Promise((r) => setTimeout(r, 2500));

const send = async (text) => {
  await page.click('[data-composer-input]');
  await page.type('[data-composer-input]', text);
  await page.keyboard.press('Enter');
};

// 1. conversation with a tool call; approve it when the card appears.
await send('看看当前目录');
for (let i = 0; i < 20; i += 1) {
  await new Promise((r) => setTimeout(r, 700));
  const allowed = await page.evaluate(() => {
    const host = document.getElementById('approvals');
    const hit = [...host.querySelectorAll('button')].find((b) => b.innerText.includes('允许一次'));
    if (!hit) return false;
    hit.click();
    return true;
  });
  if (allowed) break;
}
await new Promise((r) => setTimeout(r, 3500));
// expand the finished group so the tool row is visible
await page.evaluate(() => {
  const hit = [...document.querySelectorAll('button, [role="button"]')].find((n) => (n.innerText || '').includes('已完成'));
  hit?.click();
});
await new Promise((r) => setTimeout(r, 800));
await page.evaluate(() => {
  const rows = [...document.querySelectorAll('[class*="row"]')];
  rows.find((n) => (n.innerText || '').includes('bash'))?.click();
});
await new Promise((r) => setTimeout(r, 800));
await page.screenshot({ path: `${outDir}/kilux-conversation.png` });
console.log('chat:', (await page.evaluate(() => document.getElementById('chat').innerText)).slice(0, 300).replace(/\n/g, ' | '));

// 2. compaction marker + summary sheet
for (let i = 1; i <= 3; i += 1) { await send('压缩一下上下文'); await new Promise((r) => setTimeout(r, 2600)); }
await new Promise((r) => setTimeout(r, 1500));
const markers = await page.evaluate(() => [...document.querySelectorAll('button[data-compaction-seq]')].map((b) => b.getAttribute('data-compaction-seq')));
console.log('markers:', markers);
await page.screenshot({ path: `${outDir}/kilux-compaction.png` });
if (markers.length > 0) {
  await page.evaluate(() => document.querySelector('button[data-compaction-seq]').click());
  await new Promise((r) => setTimeout(r, 1800));
  await page.screenshot({ path: `${outDir}/kilux-summary.png` });
  console.log('summary open:', await page.evaluate(() => !document.getElementById('preview').hidden));
}
console.log('errors:', errors.slice(0, 4));
await browser.close();
