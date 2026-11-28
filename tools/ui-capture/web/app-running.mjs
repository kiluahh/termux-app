import puppeteer from 'puppeteer-core';
const [base, out] = process.argv.slice(2);
const browser = await puppeteer.launch({ executablePath: '/usr/bin/google-chrome', headless: 'new', args: ['--no-sandbox','--disable-gpu','--disable-dev-shm-usage'] });
const page = await browser.newPage();
await page.setViewport({ width: 430, height: 900, deviceScaleFactor: 2 });
await page.goto(`${base}/kilux-app.html`, { waitUntil: 'networkidle2' });
await new Promise((r) => setTimeout(r, 2500));
await page.click('[data-composer-input]');
await page.type('[data-composer-input]', '看看当前目录');
await page.keyboard.press('Enter');
const seen = [];
for (let i = 0; i < 12; i += 1) {
  const text = await page.evaluate(() => document.getElementById('chat').innerText.replace(/\n+/g, ' | ').slice(0, 160));
  seen.push(text);
  await new Promise((r) => setTimeout(r, 250));
}
const running = seen.find((t) => t.includes('分析') || t.includes('正在') || t.includes('深度求索')) ?? null;
console.log(JSON.stringify({ running, samples: [...new Set(seen)].slice(-3) }, null, 1));
await page.screenshot({ path: out });
await browser.close();
