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
for (let i = 1; i <= 4; i += 1) { await send('压缩一下上下文'); await new Promise((r) => setTimeout(r, 2600)); }
await send('/compact');
await new Promise((r) => setTimeout(r, 2600));

const markers = await page.evaluate(() => {
  const buttons = [...document.querySelectorAll('button[data-compaction-seq]')];
  return buttons.map((b) => ({ seq: b.getAttribute('data-compaction-seq'), text: b.innerText.replace(/\s+/g, ' ').trim(), disabled: b.disabled }));
});
console.log('compaction markers:', JSON.stringify(markers));
const commands = await page.evaluate(() => document.getElementById('chat').innerText.split('\n').filter((line) => line.includes('permission') || line.includes('compact')).slice(-6));
console.log('command rows:', JSON.stringify(commands));
await page.screenshot({ path: out });

if (markers.length > 0) {
  await page.evaluate(() => document.querySelector('button[data-compaction-seq]').click());
  await new Promise((r) => setTimeout(r, 1500));
  const panel = await page.evaluate(() => {
    const text = document.getElementById('chat').innerText;
    const index = text.indexOf('compacted-summary');
    return index >= 0 ? text.slice(Math.max(0, index - 300), index + 500) : text.slice(-800);
  });
  console.log('--- after click ---');
  console.log(panel);
  await page.screenshot({ path: out.replace('.png', '-open.png') });
}
console.log('errors:', errors.slice(0, 6));
await browser.close();
