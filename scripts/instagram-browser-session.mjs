#!/usr/bin/env node
// Use a dedicated local Chrome profile to save full-size public Instagram post images.

import { mkdir, writeFile } from 'node:fs/promises';
import path from 'node:path';
import process from 'node:process';
import { fileURLToPath } from 'node:url';
import { chromium } from 'playwright';

const args = process.argv.slice(2);
const loginMode = args.includes('--login');
const valueAfter = (flag) => {
  const index = args.indexOf(flag);
  return index === -1 ? '' : args[index + 1] || '';
};
const postUrl = valueAfter('--url');
const outputDir = valueAfter('--output-dir');
const scriptDir = path.dirname(fileURLToPath(import.meta.url));
const runtimeRoot = process.env.INSTAGRAM_RUNTIME_DIR || path.resolve(scriptDir, '..');
const profileDir = process.env.INSTAGRAM_BROWSER_PROFILE || path.join(runtimeRoot, 'instagram-browser-profile');
const chromePath = '/Applications/Google Chrome.app/Contents/MacOS/Google Chrome';

if (!loginMode && (!postUrl || !outputDir)) {
  console.error('Usage: instagram-browser-session.mjs --login | --url POST_URL --output-dir DIRECTORY');
  process.exit(2);
}

const context = await chromium.launchPersistentContext(profileDir, {
  executablePath: chromePath,
  headless: !loginMode,
  viewport: { width: 1280, height: 960 },
  args: ['--disable-blink-features=AutomationControlled']
});

try {
  const page = context.pages()[0] || await context.newPage();
  if (loginMode) {
    await page.goto('https://www.instagram.com/', { waitUntil: 'domcontentloaded' });
    console.log('Sign in to Instagram in the Chrome window. When finished, return here and press Ctrl+C.');
    await new Promise((resolve) => {
      const heartbeat = setInterval(() => {}, 1_000);
      process.once('SIGINT', () => {
        clearInterval(heartbeat);
        resolve();
      });
    });
    console.log('Instagram browser session saved.');
  } else {
    const canonicalUrl = new URL(postUrl);
    canonicalUrl.search = '';
    await page.goto(canonicalUrl.toString(), { waitUntil: 'domcontentloaded', timeout: 60_000 });
    await page.waitForTimeout(2_000);
    const slideImage = async () => page.locator('img').evaluateAll((images) => images
      .map((element) => {
        const bounds = element.getBoundingClientRect();
        const visibleWidth = Math.max(0, Math.min(bounds.right, innerWidth) - Math.max(bounds.left, 0));
        const visibleHeight = Math.max(0, Math.min(bounds.bottom, innerHeight) - Math.max(bounds.top, 0));
        return { src: element.currentSrc || element.src, width: element.naturalWidth, height: element.naturalHeight, visibleArea: visibleWidth * visibleHeight };
      })
      .filter((item) => item.width > 500 && item.height > 500 && item.visibleArea > 10_000)
      .sort((left, right) => right.visibleArea - left.visibleArea)[0]);
    const shortcode = new URL(postUrl).pathname.split('/').filter(Boolean).at(-1) || 'instagram-image';
    await mkdir(outputDir, { recursive: true });
    const seen = new Set();
    let saved = 0;
    for (let attempt = 1; attempt <= 20; attempt += 1) {
      const image = await slideImage();
      if (!image?.src) throw new Error('No full-size post image was rendered. Confirm the dedicated Instagram session is signed in.');
      if (!seen.has(image.src)) {
        const response = await context.request.get(image.src, { headers: { Referer: canonicalUrl.toString() } });
        if (!response.ok()) throw new Error(`Instagram image request failed (${response.status()}).`);
        const destination = path.join(outputDir, `${shortcode}_${String(saved + 1).padStart(2, '0')}.jpg`);
        await writeFile(destination, await response.body());
        seen.add(image.src);
        saved += 1;
        console.log(`${destination} (${image.width}x${image.height})`);
      }
      const next = page.getByRole('button', { name: /^Next$/i });
      if (!await next.count() || !await next.last().isVisible()) break;
      const previousSrc = image.src;
      await next.last().click();
      await page.waitForFunction((previous) => [...document.images].map((item) => {
        const bounds = item.getBoundingClientRect();
        const visibleWidth = Math.max(0, Math.min(bounds.right, innerWidth) - Math.max(bounds.left, 0));
        const visibleHeight = Math.max(0, Math.min(bounds.bottom, innerHeight) - Math.max(bounds.top, 0));
        return { src: item.currentSrc || item.src, width: item.naturalWidth, height: item.naturalHeight, visibleArea: visibleWidth * visibleHeight };
      }).filter((item) => item.width > 500 && item.height > 500 && item.visibleArea > 10_000).sort((left, right) => right.visibleArea - left.visibleArea)[0]?.src !== previous, previousSrc, { timeout: 8_000 }).catch(() => {});
      await page.waitForTimeout(500);
    }
    if (!saved) throw new Error('No images were saved from this post.');
  }
} finally {
  await context.close();
}
