// Screenshot a page with the system Chrome and dump DSH design tokens.
// Usage: node shot.mjs <url> <out.png> [width] [height]
import puppeteer from 'puppeteer-core';

const [url, out, width = '430', height = '900'] = process.argv.slice(2);
if (!url || !out) {
  console.error('usage: node shot.mjs <url> <out.png> [w] [h]');
  process.exit(2);
}

const browser = await puppeteer.launch({
  executablePath: '/usr/bin/google-chrome',
  headless: 'new',
  args: ['--no-sandbox', '--disable-gpu', '--disable-dev-shm-usage'],
});

try {
  const page = await browser.newPage();
  await page.setViewport({ width: Number(width), height: Number(height), deviceScaleFactor: 2, isMobile: true, hasTouch: true });
  await page.goto(url, { waitUntil: 'networkidle2', timeout: 45000 });
  await new Promise((resolve) => setTimeout(resolve, 2500));
  await page.screenshot({ path: out });

  const info = await page.evaluate(() => {
    const root = document.documentElement;
    const tokens = {};
    for (const sheet of Array.from(document.styleSheets)) {
      let rules;
      try { rules = sheet.cssRules; } catch { continue; }
      for (const rule of Array.from(rules)) {
        if (!rule.style) continue;
        for (const prop of Array.from(rule.style)) {
          if (prop.startsWith('--dsw-') || prop.startsWith('--dsh-')) {
            tokens[prop] = rule.style.getPropertyValue(prop).trim();
          }
        }
      }
    }
    const computed = getComputedStyle(root);
    return {
      title: document.title,
      bodyTextLength: (document.body.innerText || '').length,
      nodeCount: document.querySelectorAll('*').length,
      stylesheetCount: document.styleSheets.length,
      tokenCount: Object.keys(tokens).length,
      sample: Object.fromEntries(Object.entries(tokens).slice(0, 40)),
      bg: computed.backgroundColor,
      color: computed.color,
      font: computed.fontFamily,
    };
  });
  console.log(JSON.stringify(info, null, 2));
} finally {
  await browser.close();
}
