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
    await page.goto(postUrl, { waitUntil: 'domcontentloaded', timeout: 60_000 });
    await page.waitForTimeout(2_000);
    const image = await page.locator('img').evaluateAll((images) => images
      .map((element) => ({ src: element.currentSrc || element.src, width: element.naturalWidth, height: element.naturalHeight, alt: element.alt || '' }))
      .filter((item) => item.alt.startsWith('Photo by ') && item.width > 500 && item.height > 500)
      .sort((left, right) => (right.width * right.height) - (left.width * left.height))[0]);
    if (!image?.src) throw new Error('No full-size post image was rendered. Confirm the dedicated Instagram session is signed in.');

    const response = await context.request.get(image.src, { headers: { Referer: postUrl } });
    if (!response.ok()) throw new Error(`Instagram image request failed (${response.status()}).`);
    const bytes = await response.body();
    const shortcode = new URL(postUrl).pathname.split('/').filter(Boolean).at(-1) || 'instagram-image';
    await mkdir(outputDir, { recursive: true });
    const destination = path.join(outputDir, `${shortcode}.jpg`);
    await writeFile(destination, bytes);
    console.log(`${destination} (${image.width}x${image.height})`);
  }
} finally {
  await context.close();
}
