// Chạy MÃ CLIENT THẬT của web + mobile (packages/ts-sdk/src/realtime/seat-availability.ts) với 2 client độc lập.
// Client "web" và client "mobile" cùng theo dõi suất QA; client thứ 3 theo dõi suất khác.
// Mỗi client làm đúng việc của app: nhận sự kiện -> GET lại sơ đồ với If-None-Match (ETag).
// Chạy: node sdk-client-realtime.mjs > ../evidence/sdk-client-realtime.json
import { randomUUID } from 'node:crypto';
const { subscribeSeatAvailability, realtimeUrlFromApi } = await import('/Users/phamthihanh/KLTN/Project/worktrees/frontend-main/packages/ts-sdk/src/realtime/seat-availability.ts');
const S1 = 'a0a0a0a0-0000-4000-8000-000000000001', S2 = 'a0a0a0a0-0000-4000-8000-000000000002';
const GW = 'http://localhost:8080', INV = 'http://localhost:8092';
const sleep = (ms) => new Promise((r) => setTimeout(r, ms));
const KC = 'http://localhost:8081/realms/nexaticket/protocol/openid-connect/token';
const tok = async (u) => (await (await fetch(KC, { method: 'POST', body: new URLSearchParams({ grant_type: 'password', client_id: 'mobile-staff', username: u, password: u }) })).json()).access_token;
const [tA, tB] = await Promise.all([tok('customer'), tok('organizer')]);

function appClient(name, session) {
  const c = { name, etag: null, map: null, fetches: { s200: 0, s304: 0 }, connected: false, statusLog: [], updates: [] };
  c.refresh = async () => {
    const r = await fetch(`${GW}/v1/sessions/${session}/seats`, { headers: c.etag ? { 'If-None-Match': c.etag } : {} });
    if (r.status === 304) { c.fetches.s304++; return; }
    c.fetches.s200++; c.etag = r.headers.get('etag'); c.map = await r.json(); c.updates.push({ at: Date.now(), version: c.map.availabilityVersion });
  };
  c.stop = subscribeSeatAvailability({ baseUrl: realtimeUrlFromApi(GW), eventSessionId: session,
    onChange: () => void c.refresh(), onStatus: (s) => { c.connected = s; c.statusLog.push({ at: Date.now(), s }); } });
  return c;
}
const web = appClient('web', S1), mobile = appClient('mobile', S1), other = appClient('other-session', S2);
await Promise.all([web.refresh(), mobile.refresh(), other.refresh()]);
await sleep(1000);
const out = { realtimeUrlDerived: realtimeUrlFromApi(GW), connected: { web: web.connected, mobile: mobile.connected, other: other.connected }, steps: [] };
const seatStatus = (c, id) => c.map.seats.find((s) => s.id === id)?.status;
async function waitSeat(id, status, timeout = 6000) {
  const t0 = Date.now(); const r = {};
  while (Date.now() - t0 < timeout && (r.web == null || r.mobile == null)) {
    if (r.web == null && seatStatus(web, id) === status) r.web = Date.now() - t0;
    if (r.mobile == null && seatStatus(mobile, id) === status) r.mobile = Date.now() - t0;
    await sleep(5);
  }
  return r;
}
const seat = web.map.seats.find((s) => s.zoneCode === 'QA-SEAT' && s.status === 'AVAILABLE').id;
const hold = async (t, id) => (await fetch(`${INV}/v1/sessions/${S1}/holds`, { method: 'POST', headers: { Authorization: `Bearer ${t}`, 'Content-Type': 'application/json', 'Idempotency-Key': randomUUID() }, body: JSON.stringify({ seatIds: [id] }) })).json();
const rel = (t, id) => fetch(`${INV}/v1/holds/${id}`, { method: 'DELETE', headers: { Authorization: `Bearer ${t}` } });

// 1) Client A (customer) giữ ghế -> cả web và mobile thấy HELD
let h = await hold(tA, seat);
out.steps.push({ step: 'A holds -> both see HELD', ms: await waitSeat(seat, 'HELD') });
// 2) A nhả -> cả hai thấy AVAILABLE
await rel(tA, h.holdId);
out.steps.push({ step: 'A releases -> both see AVAILABLE', ms: await waitSeat(seat, 'AVAILABLE') });
// 3) B (organizer) giữ cùng ghế -> HELD; A thử giữ ghế đó -> 409
h = await hold(tB, seat);
out.steps.push({ step: 'B holds -> both see HELD', ms: await waitSeat(seat, 'HELD') });
const aTry = await fetch(`${INV}/v1/sessions/${S1}/holds`, { method: 'POST', headers: { Authorization: `Bearer ${tA}`, 'Content-Type': 'application/json', 'Idempotency-Key': randomUUID() }, body: JSON.stringify({ seatIds: [seat] }) });
out.steps.push({ step: 'A tries the seat B holds', status: aTry.status });
await rel(tB, h.holdId);
await waitSeat(seat, 'AVAILABLE');
// 4) Mất kết nối: đóng client mobile, thay đổi xảy ra, mở lại client mới -> GET ban đầu đúng trạng thái
mobile.stop();
h = await hold(tA, seat);
const late = appClient('mobile-reopened', S1); await late.refresh();
out.steps.push({ step: 'mobile reconnects after missed event -> initial GET shows HELD', status: seatStatus(late, seat) });
await rel(tA, h.holdId); await sleep(500);
late.stop();
out.fetchStats = { web: web.fetches, mobile: mobile.fetches, other: other.fetches };
out.otherSessionUpdatesAfterStart = other.updates.length - 1;
out.versionsSeenByWeb = web.updates.map((u) => u.version);
out.versionsMonotonic = web.updates.every((u, i) => i === 0 || u.version > web.updates[i - 1].version);
web.stop(); other.stop();
console.log(JSON.stringify(out, null, 2));
process.exit(0);
