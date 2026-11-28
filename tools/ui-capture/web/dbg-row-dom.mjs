import puppeteer from 'puppeteer-core';
const [base] = process.argv.slice(2);
const browser = await puppeteer.launch({ executablePath: '/usr/bin/google-chrome', headless: 'new', args: ['--no-sandbox','--disable-gpu'] });
const page = await browser.newPage();
await page.goto(`${base}/kilux-app.html`, { waitUntil: 'networkidle2' });
await new Promise((r) => setTimeout(r, 4000));
await page.click('#menu');
await new Promise((r) => setTimeout(r, 800));
const out = await page.evaluate(() => {
  const row = document.querySelector('#session-rows > *');
  const time = row?.querySelector('[class*="timestamp"]');
  const box = (el) => el ? (() => { const r = el.getBoundingClientRect(); return { x: Math.round(r.x), y: Math.round(r.y), w: Math.round(r.width), h: Math.round(r.height) } })() : null;
  return {
    row: box(row?.firstElementChild), time: box(time), timeText: time?.textContent,
    timeStyle: time ? { opacity: getComputedStyle(time).opacity, color: getComputedStyle(time).color, display: getComputedStyle(time).display } : null,
    host: box(document.getElementById('session-rows')),
    outlet: box(document.querySelector('[data-slot="sidebar.workspaces"]')),
  };
});
console.log(JSON.stringify(out, null, 1));
await browser.close();
