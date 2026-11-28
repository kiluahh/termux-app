import puppeteer from 'puppeteer-core';
const [base] = process.argv.slice(2);
const browser = await puppeteer.launch({ executablePath: '/usr/bin/google-chrome', headless: 'new', args: ['--no-sandbox','--disable-gpu'] });
const page = await browser.newPage();
await page.goto(`${base}/kilux-gallery.html`, { waitUntil: 'domcontentloaded' });
await page.waitForFunction(() => document.querySelectorAll('#files button').length > 0, { timeout: 60000 });
await new Promise((r) => setTimeout(r, 4000));
const out = await page.evaluate(() => {
  const all = window.__KILUX_CASES__();
  const suites = [...new Set(all.map((c) => c.suite))].slice(0, 5);
  return { total: all.length, suites, first: all.slice(0, 3) };
});
console.log(JSON.stringify(out, null, 1));
await browser.close();
