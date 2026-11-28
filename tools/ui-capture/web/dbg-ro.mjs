import puppeteer from 'puppeteer-core';
const [base, file, idx='0'] = process.argv.slice(2);
const browser = await puppeteer.launch({ executablePath: '/usr/bin/google-chrome', headless: 'new', args: ['--no-sandbox','--disable-gpu'] });
const page = await browser.newPage();
await page.goto(`${base}/kilux-gallery.html#${encodeURIComponent(file)}`, { waitUntil: 'domcontentloaded' });
await new Promise((r) => setTimeout(r, 6000));
const out = await page.evaluate(async (i) => {
  // Stub ResizeObserver like the spec's beforeEach does.
  class RO {
    constructor(cb) { this.cb = cb }
    observe(el) { this.cb([{ target: el, contentRect: { width: 320, height: 240, top: 0, left: 0, bottom: 240, right: 320 } }], this) }
    unobserve() {}
    disconnect() {}
  }
  window.ResizeObserver = RO;
  const btn = document.getElementById('files').querySelector('button[aria-current="true"]');
  const label = (btn?.textContent ?? '').replace(' / ', ' · ');
  const cases = window.__KILUX_CASES_FOR__(label);
  const res = await window.__KILUX_RUN__(label, cases[Number(i)]);
  return { label, name: cases[Number(i)], res, composer: document.querySelectorAll('[data-composer-input]').length,
           stageAtoms: document.getElementById('stage').querySelectorAll('*').length };
}, idx);
console.log(JSON.stringify(out, null, 1));
await browser.close();
