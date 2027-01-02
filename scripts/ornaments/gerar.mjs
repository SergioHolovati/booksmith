// Gera os PNGs (500x500, fundo transparente) dos ornamentos finos: um por desenho para o app (public/ornaments, o
// app espelha com CSS) e os quatro cantos para o PDF (export/ornaments). Uso:
//   node gerar.mjs <pasta-do-app> <pasta-do-pdf> [prévia.html]
// Precisa do Playwright (o do Robot serve: NODE_PATH=booksmith-tests/.venv/Lib/site-packages/Browser/wrapper/node_modules).
import { writeFileSync } from 'node:fs';
import { join } from 'node:path';
import { createRequire } from 'node:module';
import { CANTOS, DESENHOS, svg } from './desenhos.mjs';

const require = createRequire(import.meta.url);
const { chromium } = require('playwright');

const [appDir, pdfDir, previewFile] = process.argv.slice(2);
const browser = await chromium.launch({ channel: 'chrome' });
const page = await browser.newPage({ viewport: { width: 500, height: 500 } });

async function png(nome, canto, file) {
  await page.setContent(`<html><body style="margin:0;background:transparent">${svg(nome, canto)}</body></html>`);
  await page.screenshot({ path: file, omitBackground: true, clip: { x: 0, y: 0, width: 500, height: 500 } });
}

for (const nome of Object.keys(DESENHOS)) {
  await png(nome, 'tl', join(appDir, `${nome}.png`));
  for (const canto of Object.keys(CANTOS)) {
    await png(nome, canto, join(pdfDir, `${nome}-${canto}.png`));
  }
}
if (previewFile) {
  const cards = Object.keys(DESENHOS).map((n) => `<figure style="margin:8px;display:inline-block;text-align:center">` +
    `<div style="width:300px;height:300px;border:1px solid #ccc;background:#fff">${svg(n).replace('width="500" height="500"', 'width="300" height="300"')}</div>` +
    `<figcaption>${n}</figcaption></figure>`).join('');
  writeFileSync(previewFile, `<html><body style="font-family:sans-serif">${cards}</body></html>`);
}
await browser.close();
