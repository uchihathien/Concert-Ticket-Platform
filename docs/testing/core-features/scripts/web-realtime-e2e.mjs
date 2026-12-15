// E2E realtime trên WEBSITE thật (localhost:3000) bằng Playwright.
// Client A = trình duyệt (customer đăng nhập, mở trang đặt vé). Client B = tài khoản organizer gọi API giữ ghế.
// Đo: từ lúc API trả 201 đến lúc trang GET lại sơ đồ (200) và đến lúc số "còn N" trên giao diện đổi.
// Đồng thời chụp màn hình chọn ghế ở 375 / 768 / 1440 px. Chỉ chạy local.
// Chạy: node web-realtime-e2e.mjs > ../evidence/web-realtime-e2e.json
import { createRequire } from 'node:module';
import { randomUUID } from 'node:crypto';
const require = createRequire('/Users/phamthihanh/KLTN/Project/worktrees/frontend-main/node_modules/.pnpm/playwright@1.63.0/node_modules/playwright/package.json');
const { chromium } = require('playwright');

const SLUG = 'nha-hat-kich-idecaf-12-ba-mu-2';
const SESSION = '9516839b-b91a-422c-bac1-48051c2afb7c';
const BOOKING = `http://localhost:3000/booking/${SESSION}?event=${SLUG}`;
const SHOTS = new URL('../evidence/shots/', import.meta.url).pathname;
const KC = 'http://localhost:8081/realms/nexaticket/protocol/openid-connect/token';
const sleep = (ms) => new Promise((r) => setTimeout(r, ms));
const tok = async (u) => (await (await fetch(KC, { method: 'POST', body: new URLSearchParams({ grant_type: 'password', client_id: 'mobile-staff', username: u, password: u }) })).json()).access_token;
const organizer = await tok('organizer');
const out = { url: BOOKING, rounds: [] };

const browser = await chromium.launch({ channel: 'chrome' });
const ctx = await browser.newContext({ viewport: { width: 1440, height: 900 } });
const page = await ctx.newPage();
const wsUrls = []; const seatFetches = [];
page.on('websocket', (ws) => wsUrls.push(ws.url()));
page.on('response', (r) => { if (r.url().includes(`/v1/sessions/${SESSION}/seats`)) seatFetches.push({ at: Date.now(), status: r.status() }); });

// Đăng nhập qua Keycloak
await page.goto(`http://localhost:3000/login?returnUrl=${encodeURIComponent(`/booking/${SESSION}?event=${SLUG}`)}`);
await page.locator('form button[type=submit]').first().click();
await page.waitForSelector('#username', { timeout: 20000 });
await page.fill('#username', 'customer'); await page.fill('#password', 'customer');
await page.click('#kc-login');
await page.waitForURL(/localhost:3000\/booking/, { timeout: 30000 });
await page.waitForLoadState('networkidle');
await sleep(1500);
out.websocketsOpened = wsUrls;

/** Đọc số còn lại của KHU-B từ API (nguồn thật) và từ giao diện (text "còn N" trong thẻ khu). */
const apiAvailable = async (zone) => (await (await fetch(`http://localhost:8080/v1/sessions/${SESSION}/seats`)).json()).seats.filter((s) => s.zoneCode === zone && s.status === 'AVAILABLE');
const bodyText = () => page.evaluate(() => document.body.innerText);

for (let i = 0; i < 5; i++) {
  const free = await apiAvailable('KHU-B');
  const before = await bodyText();
  const nBefore = free.length;
  const fetchesBefore = seatFetches.length;
  const r = await fetch(`http://localhost:8080/v1/sessions/${SESSION}/holds`, { method: 'POST', headers: { Authorization: `Bearer ${organizer}`, 'Content-Type': 'application/json', 'Idempotency-Key': randomUUID() }, body: JSON.stringify({ seatIds: [free[0].id] }) });
  const tHold = Date.now(); const h = await r.json();
  let refetchAt = null, uiAt = null;
  const end = Date.now() + 10000;
  while (Date.now() < end && (refetchAt === null || uiAt === null)) {
    const f = seatFetches.slice(fetchesBefore).find((x) => x.at >= tHold - 50 && x.status === 200);
    if (f && refetchAt === null) refetchAt = f.at;
    if (uiAt === null) { const t = await bodyText(); if (t !== before && t.includes(String(nBefore - 1))) uiAt = Date.now(); }
    await sleep(20);
  }
  out.rounds.push({ holdStatus: r.status, availableBefore: nBefore, refetchAfterMs: refetchAt && refetchAt - tHold, uiChangedAfterMs: uiAt && uiAt - tHold });
  if (i === 0) await page.screenshot({ path: `${SHOTS}web-after-other-user-hold-1440.png`, fullPage: false });
  await fetch(`http://localhost:8080/v1/holds/${h.holdId}`, { method: 'DELETE', headers: { Authorization: `Bearer ${organizer}` } });
  await sleep(1200);
}

// Mất mạng: chặn WebSocket bằng offline, giữ ghế, bật lại mạng — giao diện có tự đúng lại không?
await ctx.setOffline(true);
const free = await apiAvailable('KHU-B'); const nBefore = free.length;
const r = await fetch(`http://localhost:8080/v1/sessions/${SESSION}/holds`, { method: 'POST', headers: { Authorization: `Bearer ${organizer}`, 'Content-Type': 'application/json', 'Idempotency-Key': randomUUID() }, body: JSON.stringify({ seatIds: [free[0].id] }) });
const h = await r.json(); await sleep(3000);
const tOnline = Date.now(); await ctx.setOffline(false);
let recoveredAt = null; const endR = Date.now() + 40000;
while (Date.now() < endR) { if ((await bodyText()).includes(String(nBefore - 1))) { recoveredAt = Date.now(); break; } await sleep(100); }
out.offlineReconnect = { holdDuringOffline: r.status, uiCorrectAfterOnlineMs: recoveredAt && recoveredAt - tOnline };
await fetch(`http://localhost:8080/v1/holds/${h.holdId}`, { method: 'DELETE', headers: { Authorization: `Bearer ${organizer}` } });

// Ảnh màn hình chọn ghế nhiều kích thước
for (const [w, hgt] of [[375, 812], [768, 1024], [1440, 900]]) {
  await page.setViewportSize({ width: w, height: hgt });
  await sleep(800);
  await page.screenshot({ path: `${SHOTS}web-booking-${w}.png`, fullPage: true });
  out[`overflow_${w}`] = await page.evaluate(() => document.documentElement.scrollWidth > window.innerWidth);
}
out.wsCountAtEnd = wsUrls.length;
await browser.close();
console.log(JSON.stringify(out, null, 2));
