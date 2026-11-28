import puppeteer from 'puppeteer-core';
const [base] = process.argv.slice(2);
const browser = await puppeteer.launch({ executablePath: '/usr/bin/google-chrome', headless: 'new', args: ['--no-sandbox','--disable-gpu'] });
const page = await browser.newPage();
await page.setViewport({ width: 430, height: 900 });
await page.goto(`${base}/kilux-app.html`, { waitUntil: 'networkidle2' });
await new Promise((r) => setTimeout(r, 4000));
await page.click('#menu');
await new Promise((r) => setTimeout(r, 600));
const out = await page.evaluate(() => {
  const drawer = document.getElementById('drawer');
  const slots = [...drawer.querySelectorAll('[data-slot]')].map((el) => ({
    slot: el.getAttribute('data-slot'),
    box: (() => { const r = el.getBoundingClientRect(); return { y: Math.round(r.y), h: Math.round(r.height) } })(),
    children: el.children.length,
  }));
  const children = [...drawer.children].map((el) => ({ tag: el.tagName, id: el.id, cls: el.className, h: Math.round(el.getBoundingClientRect().height) }));
  return { slots, children };
});
console.log(JSON.stringify(out, null, 1));
await browser.close();
