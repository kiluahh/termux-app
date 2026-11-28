import puppeteer from 'puppeteer-core';
const [base] = process.argv.slice(2);
const browser = await puppeteer.launch({ executablePath: '/usr/bin/google-chrome', headless: 'new', args: ['--no-sandbox','--disable-gpu'] });
const page = await browser.newPage();
await page.setViewport({ width: 430, height: 900 });
await page.goto(`${base}/kilux-app.html`, { waitUntil: 'networkidle2' });
await new Promise((r) => setTimeout(r, 4000));
await page.click('#menu');
await new Promise((r) => setTimeout(r, 600));
await page.evaluate(() => document.querySelector('.kw-section-actions button:last-child')?.click());
await new Promise((r) => setTimeout(r, 600));
const out = await page.evaluate(() => {
  const hits = [...document.querySelectorAll('*')].filter((el) => (el.textContent || '').trim() === '单列表');
  return hits.map((el) => ({ tag: el.tagName, cls: el.className, role: el.getAttribute('role'), parentCls: el.parentElement?.className, grandCls: el.parentElement?.parentElement?.className }));
});
console.log(JSON.stringify(out, null, 1));
await browser.close();
