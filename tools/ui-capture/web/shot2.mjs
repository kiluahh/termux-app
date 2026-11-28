// Screenshot the DSH web app after dismissing first-run dialogs, and dump tokens.
// Usage: node shot2.mjs <url> <out.png> [width] [height]
import puppeteer from 'puppeteer-core';

const [url, out, width = '430', height = '900'] = process.argv.slice(2);
const DISMISS = ['继续', '知道了', '开始使用', '关闭', '稍后', '×', '✕', 'Got it', 'Continue'];

const browser = await puppeteer.launch({
  executablePath: '/usr/bin/google-chrome',
  headless: 'new',
  args: ['--no-sandbox', '--disable-gpu', '--disable-dev-shm-usage'],
});

try {
  const page = await browser.newPage();
  await page.setViewport({ width: Number(width), height: Number(height), deviceScaleFactor: 2, isMobile: true, hasTouch: true });
  await page.goto(url, { waitUntil: 'networkidle2', timeout: 45000 });
  await new Promise((r) => setTimeout(r, 2000));

  // Press Escape once, then click through first-run dialogs.
  await page.keyboard.press('Escape').catch(() => {});
  await new Promise((r) => setTimeout(r, 400));
  // Click through first-run dialogs.
  for (let round = 0; round < 4; round += 1) {
    const clicked = await page.evaluate((labels) => {
      const nodes = Array.from(document.querySelectorAll('button, [role="button"], a'));
      const hit = nodes.find((n) => labels.includes((n.innerText || '').trim()));
      if (hit) { hit.click(); return (hit.innerText || '').trim(); }
      return null;
    }, DISMISS);
    if (!clicked) break;
    await new Promise((r) => setTimeout(r, 800));
  }
  await new Promise((r) => setTimeout(r, 1200));
  await page.screenshot({ path: out });

  const info = await page.evaluate(() => {
    const tokens = {};
    for (const sheet of Array.from(document.styleSheets)) {
      let rules;
      try { rules = sheet.cssRules; } catch { continue; }
      for (const rule of Array.from(rules)) {
        const style = rule.style;
        if (!style || typeof style.length !== 'number') continue;
        for (let i = 0; i < style.length; i += 1) {
          const prop = style[i];
          if (typeof prop !== 'string') continue;
          if (prop.startsWith('--dsw-') || prop.startsWith('--dsh-')) {
            tokens[prop] = style.getPropertyValue(prop).trim();
          }
        }
      }
    }
    const computed = getComputedStyle(document.documentElement);
    return {
      title: document.title,
      text: (document.body.innerText || '').slice(0, 600),
      nodeCount: document.querySelectorAll('*').length,
      tokenCount: Object.keys(tokens).length,
      tokens: Object.fromEntries(Object.entries(tokens).slice(0, 60)),
      bg: computed.backgroundColor,
      fg: computed.color,
      font: computed.fontFamily,
    };
  });
  const fs = await import('node:fs');
  fs.writeFileSync(out.replace(/\.png$/, '.tokens.json'), JSON.stringify(info.tokens, null, 2));
  console.log(JSON.stringify({ ...info, tokens: 'written to file', tokenFile: out.replace(/\.png$/, '.tokens.json') }, null, 2));
} finally {
  await browser.close();
}
