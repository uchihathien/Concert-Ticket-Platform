// Đo độ trễ realtime chính xác hơn: khớp sự kiện theo availabilityVersion, đo từ lúc GỬI request
// và từ lúc NHẬN response; thêm loạt thay đổi dồn dập để xem gộp sự kiện và thứ tự version.
// Chạy: node realtime-latency.mjs > ../evidence/realtime-latency.json
import { randomUUID } from 'node:crypto';

const KC = 'http://localhost:8081/realms/nexaticket/protocol/openid-connect/token';
const GW = 'http://localhost:8080', INV = 'http://localhost:8092', WS = 'ws://localhost:8100';
const S1 = 'a0a0a0a0-0000-4000-8000-000000000001', S2 = 'a0a0a0a0-0000-4000-8000-000000000002';
const sleep = (ms) => new Promise((r) => setTimeout(r, ms));
const pct = (v, p) => { const s = [...v].sort((a, b) => a - b); return s[Math.min(s.length - 1, Math.ceil((p / 100) * s.length) - 1)]; };
const tok = async (u) => (await (await fetch(KC, { method: 'POST', body: new URLSearchParams({ grant_type: 'password', client_id: 'mobile-staff', username: u, password: u }) })).json()).access_token;
const tokens = await Promise.all(['customer', 'organizer', 'staff', 'superadmin'].map(tok));

function client(session) {
  const c = { events: [] };
  return new Promise((res) => {
    c.ws = new WebSocket(`${WS}/ws/sessions/${session}`);
    c.ws.onopen = () => res(c);
    c.ws.onmessage = (m) => c.events.push({ at: performance.now(), ...JSON.parse(m.data) });
  });
}
async function hold(t, seat) {
  const sent = performance.now();
  const r = await fetch(`${INV}/v1/sessions/${S1}/holds`, { method: 'POST', headers: { Authorization: `Bearer ${t}`, 'Content-Type': 'application/json', 'Idempotency-Key': randomUUID() }, body: JSON.stringify({ seatIds: [seat] }) });
  const j = await r.json();
  return { sent, received: performance.now(), status: r.status, ...j };
}
const release = (t, id) => fetch(`${INV}/v1/holds/${id}`, { method: 'DELETE', headers: { Authorization: `Bearer ${t}` } });
const seats = async () => (await (await fetch(`${GW}/v1/sessions/${S1}/seats`)).json()).seats.filter((s) => s.zoneCode === 'QA-SEAT' && s.status === 'AVAILABLE').map((s) => s.id);
async function waitVersion(c, v, timeout = 3000) {
  const end = performance.now() + timeout;
  while (performance.now() < end) { const e = c.events.find((x) => x.version >= v); if (e) return e; await sleep(2); }
  return null;
}

const A = await client(S1), B = await client(S1), C = await client(S2);
const fromSend = [], fromResp = [], uiReady = [], made = [];
const free = await seats();
for (let i = 0; i < 30; i++) {
  const h = await hold(tokens[i % 4], free[i]);
  made.push(h);
  const [ea, eb] = await Promise.all([waitVersion(A, h.availabilityVersion), waitVersion(B, h.availabilityVersion)]);
  for (const e of [ea, eb]) if (e) { fromSend.push(e.at - h.sent); fromResp.push(e.at - h.received); }
  // "Giao diện sẵn sàng" = nhận sự kiện + GET lại sơ đồ (như useSeatMap/mobile làm)
  if (ea) { await fetch(`${GW}/v1/sessions/${S1}/seats`); uiReady.push(performance.now() - h.sent); }
  await sleep(250); // tách các lượt khỏi cửa sổ gộp 200 ms
}
const result = {
  rounds: 30, eventsExpected: 60, eventsMatched: fromSend.length,
  latencyFromRequestSentMs: { avg: +(fromSend.reduce((a, b) => a + b, 0) / fromSend.length).toFixed(1), p50: +pct(fromSend, 50).toFixed(1), p95: +pct(fromSend, 95).toFixed(1), max: +Math.max(...fromSend).toFixed(1) },
  latencyFromResponseMs: { avg: +(fromResp.reduce((a, b) => a + b, 0) / fromResp.length).toFixed(1), p95: +pct(fromResp, 95).toFixed(1), min: +Math.min(...fromResp).toFixed(1), max: +Math.max(...fromResp).toFixed(1) },
  uiReadyFromRequestSentMs: { avg: +(uiReady.reduce((a, b) => a + b, 0) / uiReady.length).toFixed(1), p95: +pct(uiReady, 95).toFixed(1) },
  crossSessionEventsOnS2Client: C.events.length,
};

// Loạt dồn dập: 20 giữ chỗ song song -> bao nhiêu sự kiện, version có tăng đơn điệu, version cuối có khớp?
const before = A.events.length;
const burstSeats = (await seats()).slice(0, 20);
const burst = await Promise.all(burstSeats.map((s, i) => hold(tokens[i % 4], s)));
const maxV = Math.max(...burst.map((b) => b.availabilityVersion));
await waitVersion(A, maxV, 3000); await sleep(400);
const evs = A.events.slice(before);
result.burst = { holds: burst.filter((b) => b.status === 201).length, eventsReceived: evs.length, versions: evs.map((e) => e.version),
  monotonic: evs.every((e, i) => i === 0 || e.version > evs[i - 1].version), lastEventVersion: evs.at(-1)?.version, maxResponseVersion: maxV };

// dọn: nhả mọi giữ chỗ đã tạo
const all = [...made, ...burst];
for (const h of all) for (const t of tokens) { const r = await release(t, h.holdId); if (r.status === 204) break; }
console.log(JSON.stringify(result, null, 2));
for (const c of [A, B, C]) c.ws.close();
