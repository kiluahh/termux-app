import puppeteer from 'puppeteer-core';
const [base, out] = process.argv.slice(2);
const browser = await puppeteer.launch({ executablePath: '/usr/bin/google-chrome', headless: 'new', args: ['--no-sandbox','--disable-gpu','--disable-dev-shm-usage'] });
const page = await browser.newPage();
await page.setViewport({ width: 430, height: 900, deviceScaleFactor: 2 });
const errs = [];
page.on('pageerror', (e) => errs.push(e.message.slice(0, 140)));
await page.goto(`${base}/kilux-app.html`, { waitUntil: 'networkidle2' });
await new Promise((r) => setTimeout(r, 4000));
await page.click('#menu');
await new Promise((r) => setTimeout(r, 700));
const opened = await page.evaluate(() => {
  const btn = [...document.querySelectorAll('.kw-section-actions button')].find((b) => (b.getAttribute('aria-label') || '') === '添加工作区');
  btn?.click();
  return !!btn;
});
await new Promise((r) => setTimeout(r, 1200));
const picker = await page.evaluate(() => ({
  open: document.querySelector('.kw-picker') !== null,
  path: document.querySelector('.kw-picker-path')?.textContent,
  rows: [...document.querySelectorAll('.kw-picker-row')].map((el) => (el.textContent || '').trim()).slice(0, 8),
}));
await page.screenshot({ path: out });
// navigate up one level then confirm
await page.evaluate(() => {
  const up = [...document.querySelectorAll('.kw-picker-row')].find((el) => (el.textContent || '').includes('上一级'));
  up?.click();
});
await new Promise((r) => setTimeout(r, 900));
const afterUp = await page.evaluate(() => document.querySelector('.kw-picker-path')?.textContent);
await page.evaluate(() => {
  const confirm = document.querySelector('.kw-picker-confirm');
  confirm?.click();
});
await new Promise((r) => setTimeout(r, 2000));
const after = await page.evaluate(() => ({
  pickerClosed: document.querySelector('.kw-picker') === null,
  groups: [...document.querySelectorAll('.kw-group .kw-project')].map((el) => (el.textContent || '').trim()),
  rows: document.querySelectorAll('#session-rows [role="treeitem"]').length,
}));
console.log(JSON.stringify({ opened, picker, afterUp, after, errs: errs.slice(0, 2) }, null, 1));
await browser.close();
