import puppeteer from 'puppeteer-core';
const [url, sel] = process.argv.slice(2);
const browser = await puppeteer.launch({ executablePath: '/usr/bin/google-chrome', headless: 'new', args: ['--no-sandbox','--disable-gpu'] });
const page = await browser.newPage();
await page.setViewport({ width: 430, height: 900, deviceScaleFactor: 2 });
await page.goto(url, { waitUntil: 'networkidle2' });
await new Promise(r => setTimeout(r, 3000));
const out = await page.evaluate((sel) => {
  const el = document.querySelector(sel);
  if (!el) return { missing: true };
  const cs = getComputedStyle(el);
  const box = el.getBoundingClientRect();
  return {
    cls: el.className, box: { x: box.x, y: box.y, w: box.width, h: box.height },
    bg: cs.backgroundColor, border: cs.border, radius: cs.borderRadius, boxShadow: cs.boxShadow,
    tokens: ['--dsw-alias-bg-base','--dsw-alias-bg-elevated','--dsw-alias-border-base','--dsw-alias-line-base'].map(t => [t, getComputedStyle(document.documentElement).getPropertyValue(t)]),
  };
}, sel);
console.log(JSON.stringify(out, null, 1));
await browser.close();
