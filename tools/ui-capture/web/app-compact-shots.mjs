import puppeteer from 'puppeteer-core';
const [base, outDir] = process.argv.slice(2);
const browser = await puppeteer.launch({ executablePath: '/usr/bin/google-chrome', headless: 'new', args: ['--no-sandbox','--disable-gpu','--disable-dev-shm-usage'] });
const page = await browser.newPage();
await page.setViewport({ width: 430, height: 900, deviceScaleFactor: 2 });
await page.goto(`${base}/kilux-app.html`, { waitUntil: 'networkidle2' });
await new Promise((r) => setTimeout(r, 2500));
const send = async (text) => {
  await page.click('[data-composer-input]');
  await page.type('[data-composer-input]', text);
  await page.keyboard.press('Enter');
};
for (let i = 1; i <= 4; i += 1) { await send('压缩一下上下文'); await new Promise((r) => setTimeout(r, 2600)); }
await send('/compact');
await new Promise((r) => setTimeout(r, 3000));
await page.evaluate(() => {
  const marker = document.querySelector('button[data-compaction-seq]');
  marker?.scrollIntoView({ block: 'center' });
  document.activeElement?.blur();
});
await new Promise((r) => setTimeout(r, 600));
await page.screenshot({ path: `${outDir}/kilux-compaction.png` });
console.log('markers:', await page.evaluate(() => document.querySelectorAll('button[data-compaction-seq]').length));
console.log('command rows:', await page.evaluate(() => document.getElementById('chat').innerText.split('\n').filter((l) => l.includes('compact')).slice(-3)));
await browser.close();
