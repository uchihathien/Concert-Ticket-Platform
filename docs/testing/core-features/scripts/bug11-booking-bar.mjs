// Kiểm tra lại BUG-11: thanh mua dính đáy trang đặt vé web ở 375 / 390 / 768 / 1440 px.
// Đo chiều cao thanh, tỉ lệ so với màn hình, bề rộng ô mã khuyến mãi — trước và sau khi chọn 1 vé.
// Chọn vé chỉ đổi state phía trình duyệt (chưa gọi API giữ chỗ), nên không đụng tồn kho. Chỉ chạy local.
// Chạy: node bug11-booking-bar.mjs > ../evidence/bug11-booking-bar.json
import { createRequire } from 'node:module';
const require = createRequire('/Users/phamthihanh/KLTN/Project/worktrees/frontend-main/node_modules/.pnpm/playwright@1.63.0/node_modules/playwright/package.json');
const { chromium } = require('playwright');

const SLUG = 'nha-hat-kich-idecaf-12-ba-mu-2';
const SESSION = '9516839b-b91a-422c-bac1-48051c2afb7c';
const SHOTS = new URL('../evidence/shots/', import.meta.url).pathname;
const sleep = (ms) => new Promise((r) => setTimeout(r, ms));

const browser = await chromium.launch({ channel: 'chrome' });
const ctx = await browser.newContext({ viewport: { width: 375, height: 812 } });
const page = await ctx.newPage();
await page.goto(`http://localhost:3000/login?returnUrl=${encodeURIComponent(`/booking/${SESSION}?event=${SLUG}`)}`);
await page.locator('form button[type=submit]').first().click();
await page.waitForSelector('#username', { timeout: 20000 });
await page.fill('#username', 'customer'); await page.fill('#password', 'customer');
await page.click('#kc-login');
await page.waitForURL(/localhost:3000\/booking/, { timeout: 30000 });
await page.waitForLoadState('networkidle');
await sleep(1500);

const measure = () => page.evaluate(() => {
  const bar = document.querySelector('aside[aria-label="Vé đã chọn"]');
  const r = bar.getBoundingClientRect();
  const input = document.querySelector('input[aria-label="Mã khuyến mãi"]');
  const ir = input?.getBoundingClientRect();
  const cta = [...bar.querySelectorAll('button')].find((b) => /Giữ chỗ/.test(b.textContent));
  return {
    barHeight: Math.round(r.height),
    viewportHeight: window.innerHeight,
    barPct: Math.round((r.height / window.innerHeight) * 100),
    promoVisible: !!ir && ir.width > 0,
    promoInputWidth: ir ? Math.round(ir.width) : null,
    ctaVisible: !!cta && cta.getBoundingClientRect().bottom <= window.innerHeight,
    overflowX: document.documentElement.scrollWidth > window.innerWidth,
  };
});

const out = {};
for (const [w, h] of [[375, 812], [390, 844], [768, 1024], [1440, 900]]) {
  await page.setViewportSize({ width: w, height: h });
  await sleep(600);
  out[`${w}_empty`] = await measure();
  await page.screenshot({ path: `${SHOTS}bug11-after-${w}-empty.png` });
  await page.locator('button[aria-label^="Thêm một vé"]').first().click();
  await sleep(400);
  out[`${w}_picked`] = await measure();
  await page.screenshot({ path: `${SHOTS}bug11-after-${w}-picked.png` });
  await page.locator('button[aria-label^="Bớt một vé"]').first().click();
  await sleep(300);
}
await browser.close();
console.log(JSON.stringify(out, null, 2));
