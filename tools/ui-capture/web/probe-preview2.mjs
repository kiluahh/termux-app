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
const send = async (text) => {
  await page.click('[data-composer-input]');
  await page.type('[data-composer-input]', text);
  await page.keyboard.press('Enter');
};
for (let i = 1; i <= 4; i += 1) { await send('压缩一下上下文'); await new Promise((r) => setTimeout(r, 2400)); }
const markers = await page.evaluate(() => [...document.querySelectorAll('button[data-compaction-seq]')].map((b) => b.getAttribute('data-compaction-seq')));
console.log('markers:', markers);
await page.evaluate(() => document.querySelector('button[data-compaction-seq]').click());
await new Promise((r) => setTimeout(r, 1800));
console.log('preview:', await page.evaluate(() => {
  const host = document.getElementById('preview');
  return { hidden: host.hidden, text: host.innerText.slice(0, 300), hasMarkdown: host.querySelector('[data-document-markdown]') !== null };
}));
await page.screenshot({ path: out });
console.log('errors:', errors.slice(0, 5));
await browser.close();
