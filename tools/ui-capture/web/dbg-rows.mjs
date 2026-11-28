import puppeteer from 'puppeteer-core';
const [base] = process.argv.slice(2);
const browser = await puppeteer.launch({ executablePath: '/usr/bin/google-chrome', headless: 'new', args: ['--no-sandbox','--disable-gpu'] });
const page = await browser.newPage();
const logs = [];
page.on('console', (m) => { if (['warning','error'].includes(m.type())) logs.push(m.text().slice(0, 160)); });
page.on('pageerror', (e) => logs.push('pageerror: ' + e.message.slice(0, 160)));
await page.goto(`${base}/kilux-app.html`, { waitUntil: 'networkidle2' });
await new Promise((r) => setTimeout(r, 4000));
await page.click('#menu');
await new Promise((r) => setTimeout(r, 800));
const out = await page.evaluate(() => ({
  hasHost: document.getElementById('session-rows') !== null,
  hostChildren: document.getElementById('session-rows')?.children.length ?? -1,
  outletChildren: document.querySelector('[data-slot="sidebar.workspaces"]')?.children.length ?? -1,
  wordmark: document.querySelector('[data-slot="sidebar.brand.name"]')?.textContent,
  drawerText: document.getElementById('drawer').innerText.slice(0, 200),
}));
console.log(JSON.stringify({ ...out, logs: logs.slice(0, 4) }, null, 1));
await browser.close();
