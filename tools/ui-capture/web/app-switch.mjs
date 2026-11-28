import puppeteer from 'puppeteer-core';
const [base, out] = process.argv.slice(2);
const browser = await puppeteer.launch({ executablePath: '/usr/bin/google-chrome', headless: 'new', args: ['--no-sandbox','--disable-gpu','--disable-dev-shm-usage'] });
const page = await browser.newPage();
await page.setViewport({ width: 430, height: 900, deviceScaleFactor: 2 });
const errs = [];
page.on('pageerror', (e) => errs.push(e.message.slice(0, 140)));
await page.goto(`${base}/kilux-app.html`, { waitUntil: 'networkidle2' });
await new Promise((r) => setTimeout(r, 3500));
await page.click('#menu');
await new Promise((r) => setTimeout(r, 900));
const before = await page.evaluate(() => ({
  rows: [...document.querySelectorAll('#session-rows > *')].slice(0, 5).map((el) => (el.innerText || '').replace(/\n+/g, ' ').trim()).filter(Boolean),
  count: document.querySelectorAll('#session-rows > *').length,
}));
// click the second distinct row that is a session with a real title
const clicked = await page.evaluate(() => {
  const rows = [...document.querySelectorAll('#session-rows > *')];
  const target = rows.find((el) => (el.innerText || '').trim());
  if (!target) return null;
  const text = (target.innerText || '').trim();
  target.click();
  return text;
});
await new Promise((r) => setTimeout(r, 2500));
const after = await page.evaluate(() => document.getElementById('chat').innerText.replace(/\n+/g, ' | ').slice(0, 160));
console.log(JSON.stringify({ before, clicked, after, errs: errs.slice(0, 2) }, null, 1));
await page.screenshot({ path: out });
await browser.close();
