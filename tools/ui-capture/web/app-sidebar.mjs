import puppeteer from 'puppeteer-core';
const [base, out] = process.argv.slice(2);
const browser = await puppeteer.launch({ executablePath: '/usr/bin/google-chrome', headless: 'new', args: ['--no-sandbox','--disable-gpu','--disable-dev-shm-usage'] });
const page = await browser.newPage();
await page.setViewport({ width: 430, height: 900, deviceScaleFactor: 2 });
const errs = [];
page.on('pageerror', (e) => errs.push('pageerror: ' + e.message.slice(0, 160)));
page.on('console', (m) => { if (m.type() === 'warning' || m.type() === 'error') errs.push(m.text().slice(0, 220)); });
await page.goto(`${base}/kilux-app.html`, { waitUntil: 'networkidle2' });
await new Promise((r) => setTimeout(r, 2500));
// create content in two sessions
for (const text of ['看看当前目录', '第二个问题']) {
  await page.click('[data-composer-input]');
  await page.type('[data-composer-input]', text);
  await page.keyboard.press('Enter');
  await new Promise((r) => setTimeout(r, 4000));
  if (text === '看看当前目录') {
    await page.click('#menu');
    await new Promise((r) => setTimeout(r, 500));
    await page.evaluate(() => {
      const btn = [...document.querySelectorAll('#drawer button')].find((b) => (b.getAttribute('aria-label') || '').includes('新建会话'));
      btn?.click();
    });
    await new Promise((r) => setTimeout(r, 1200));
  }
}
await page.click('#menu');
await new Promise((r) => setTimeout(r, 900));
const info = await page.evaluate(() => ({
  drawerText: document.getElementById('drawer').innerText.replace(/\n+/g, ' | ').slice(0, 300),
  buttons: [...document.querySelectorAll('#drawer button')].map((b) => (b.innerText || b.getAttribute('aria-label') || '').trim()).filter(Boolean).slice(0, 12),
}));
console.log(JSON.stringify({ ...info, errs: errs.slice(0, 3) }, null, 1));
await page.screenshot({ path: out });
await browser.close();
