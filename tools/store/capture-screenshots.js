// Capture RuStore screenshots from a running RetroRadio debug build.
// Usage: see tools/store/README.md
const { chromium } = require('playwright');
const { execFileSync } = require('child_process');
const fs = require('fs');
const path = require('path');

const repoRoot = path.resolve(__dirname, '..', '..');
const outDir = process.env.OUT_DIR || path.join(repoRoot, 'store', 'screenshots', 'phone');
const cdpUrl = process.env.CDP_URL || 'http://127.0.0.1:9229';
const adb = process.env.ADB || 'adb';

fs.mkdirSync(outDir, { recursive: true });

async function main() {
  const browser = await chromium.connectOverCDP(cdpUrl);
  const page = browser.contexts()[0].pages()[0];
  page.setDefaultTimeout(20000);
  const errors = [];
  page.on('pageerror', error => errors.push(error.message));

  const shot = async name => {
    const file = path.join(outDir, name);
    await page.screenshot({ path: file, scale: 'device', animations: 'disabled' });
    console.log('saved', path.relative(repoRoot, file), fs.statSync(file).size, 'bytes');
  };
  const mainText = async (limit = 260) => page.evaluate(max => {
    const el = document.querySelector('.rr-main');
    return el ? el.innerText.replace(/\n{2,}/g, '\n').slice(0, max) : '';
  }, limit);
  const waitNoLoader = async (timeout = 12000) => {
    try {
      await page.waitForFunction(
        () => !document.querySelector('.rr-loading:not([hidden])'),
        null, { timeout });
    } catch (error) {
      console.log('warning: loader did not disappear');
    }
  };
  const goRadio = async () => {
    for (let i = 0; i < 4; i++) {
      const handled = await page.evaluate(
        () => typeof window.retroBack === 'function' ? window.retroBack() : false);
      if (!handled) break;
      await page.waitForTimeout(300);
    }
    await page.locator('button[data-action="nav"]', { hasText: 'Радио' }).first().click();
    await page.waitForTimeout(800);
  };

  await page.evaluate(() => document.getElementById('retro-radio-preview')?.classList.remove('rr-newyear'));
  await goRadio();

  const selectedHome = await page.evaluate(
    () => document.querySelector('[data-select="home"]')?.innerText || '');
  if (!selectedHome.includes('Подборки')) {
    await page.locator('[data-select="home"]').click();
    await page.waitForTimeout(500);
    await page.locator('button[data-action="choose-option"][data-value="playlists"]').click();
    await page.waitForTimeout(2000);
  }
  await waitNoLoader(5000);
  console.log('home:', await mainText(120));
  await shot('01-home.png');

  if (await page.locator('[data-action="open-playlist"]').count()) {
    await page.locator('[data-action="open-playlist"]').first().click();
    await page.waitForTimeout(1000);
    console.log('playlist:', await mainText(120));
    await shot('02-playlist.png');

    if (await page.locator('[data-action="play-track"]').count()) {
      await page.locator('[data-action="play-track"]').first().click();
      await page.waitForTimeout(3000);
      const open = page.locator('[data-action="open-player"]').first();
      if (await open.count()) {
        await open.click({ force: true }).catch(() => {});
        await page.waitForTimeout(1500);
      }
      console.log('player:', await page.evaluate(() => {
        const panel = document.querySelector('.rr-player-panel');
        return panel ? { className: panel.className, text: panel.innerText.slice(0, 120) } : null;
      }));
      await shot('03-player.png');
      const pause = page.locator('[data-action="toggle-play"]').first();
      if (await pause.count()) await pause.click({ force: true }).catch(() => {});
      await page.waitForTimeout(400);
      for (let i = 0; i < 4; i++) {
        const handled = await page.evaluate(
          () => typeof window.retroBack === 'function' ? window.retroBack() : false);
        if (!handled) break;
        await page.waitForTimeout(300);
      }
    }
  }

  await page.locator('button[data-action="nav"]', { hasText: 'Платформы' }).first().click();
  await page.waitForTimeout(1200);
  console.log('platforms:', await page.evaluate(
    () => document.querySelectorAll('[data-platform], .rr-platform').length));
  await shot('04-platforms.png');

  await page.locator('button[data-action="nav"]', { hasText: 'Поиск' }).first().click();
  await page.waitForTimeout(700);
  const query = page.locator('#rr-query');
  if (await query.count()) {
    await query.fill('Sonic');
    await page.waitForTimeout(600);
    try { execFileSync(adb, ['shell', 'input', 'keyevent', '111'], { stdio: 'ignore' }); } catch (error) {}
    await page.evaluate(() => document.activeElement?.blur());
    await waitNoLoader(12000);
    await page.waitForTimeout(1200);
  }
  console.log('search:', await mainText(120));
  await shot('05-search.png');

  await page.locator('button[data-action="nav"]', { hasText: 'Топы' }).first().click();
  await page.waitForTimeout(1200);
  await waitNoLoader(12000);
  await page.waitForTimeout(1000);
  console.log('tops:', await mainText(120));
  await shot('06-tops.png');

  await page.locator('[data-action="settings"]').first().click();
  await page.waitForTimeout(1000);
  console.log('settings:', await mainText(120));
  await shot('07-settings.png');

  if (errors.length) console.log('page errors:', errors);
  await browser.close();
}

main().catch(error => {
  console.error(error);
  process.exit(1);
});
