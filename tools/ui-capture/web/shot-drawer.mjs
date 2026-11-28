import puppeteer from 'puppeteer-core';
const [base, out] = process.argv.slice(2);
const browser = await puppeteer.launch({ executablePath: '/usr/bin/google-chrome', headless: 'new', args: ['--no-sandbox','--disable-gpu','--disable-dev-shm-usage'] });
const page = await browser.newPage();
const cdp = await page.createCDPSession();
// Headless reports no pointer, which lands DSH on its touch styles; the app is a
// desktop-shaped sidebar here, so state a fine hover pointer explicitly.
await cdp.send('Emulation.setEmulatedMedia', {
  features: [{ name: 'hover', value: 'hover' }, { name: 'pointer', value: 'fine' }],
});
await page.setViewport({ width: 430, height: 900, deviceScaleFactor: 2, isMobile: true, hasTouch: true });
await page.goto(`${base}/kilux-app.html`, { waitUntil: 'networkidle2' });
await new Promise((r) => setTimeout(r, 3500));
await page.click('#menu');
await new Promise((r) => setTimeout(r, 1000));
const info = await page.evaluate(() => ({
  rows: document.querySelectorAll('#session-rows > *').length,
  first: [...document.querySelectorAll('#session-rows > *')].slice(0, 4).map((el) => (el.innerText || '').replace(/\n+/g, ' ').trim()),
}));
console.log(JSON.stringify(info));
await page.screenshot({ path: out });
await browser.close();
