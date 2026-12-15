// Seat map audit trên hệ thống LOCAL: tạo sơ đồ động qua API quản trị -> publish -> so khớp catalog / inventory / public API.
// Dữ liệu test: địa điểm + sự kiện tên "QA-AUDIT ..." thuộc tổ chức "chu-to-chuc"; cuối script gỡ bán và xoá sự kiện nếu được.
// Chạy: node seatmap-e2e.mjs > ../evidence/seatmap-e2e.json
import { randomUUID } from 'node:crypto';
const GW = 'http://localhost:8080';
const ORG = '2f7ec7fc-efae-4154-84a3-c05e81ded22c';
const KC = 'http://localhost:8081/realms/nexaticket/protocol/openid-connect/token';
const sleep = (ms) => new Promise((r) => setTimeout(r, ms));
const tok = async (u) => (await (await fetch(KC, { method: 'POST', body: new URLSearchParams({ grant_type: 'password', client_id: 'mobile-staff', username: u, password: u }) })).json()).access_token;
const T = await tok('organizer'); const TC = await tok('customer');
async function api(method, path, body, t = T) {
  const r = await fetch(GW + path, { method, headers: { Authorization: `Bearer ${t}`, 'Content-Type': 'application/json', 'Idempotency-Key': randomUUID() }, body: body ? JSON.stringify(body) : undefined });
  const text = await r.text(); let json = null; try { json = JSON.parse(text); } catch {}
  return { status: r.status, json, text: json ? undefined : text.slice(0, 300) };
}
const out = { steps: [] };
const step = (name, data) => { out.steps.push({ name, ...data }); console.error(name, JSON.stringify(data).slice(0, 300)); };
const stamp = Date.now().toString(36);

// 1. Địa điểm + sơ đồ động
const venue = await api('POST', `/v1/organizations/${ORG}/venues`, { name: `QA-AUDIT Venue ${stamp}`, city: 'Hà Nội', address: 'QA' });
step('create venue', { status: venue.status, id: venue.json?.id });
const zones = [
  { zoneCode: 'VIP', name: 'QA VIP', kind: 'SEATED', rowCount: 3, seatsPerRow: 8, sortOrder: 1, layoutShape: 'GRID', originX: 40, originY: 30, rotationDeg: 0 },
  { zoneCode: 'ARC', name: 'QA Cung', kind: 'SEATED', rowCount: 4, seatsPerRow: 12, sortOrder: 2, layoutShape: 'ARC', originX: 50, originY: 20, innerRadius: 22, startAngleDeg: 30, endAngleDeg: 150 },
  { zoneCode: 'WING', name: 'QA Cánh', kind: 'SEATED', rowCount: 10, seatsPerRow: 3, sortOrder: 3, layoutShape: 'GRID', originX: 10, originY: 40, rotationDeg: 90 },
  { zoneCode: 'TBL', name: 'QA Bàn', kind: 'SEATED', rowCount: 4, seatsPerRow: 6, sortOrder: 4, layoutShape: 'TABLE', originX: 80, originY: 60, innerRadius: 3 },
  { zoneCode: 'GA', name: 'QA Đứng', kind: 'STANDING', capacity: 25, sortOrder: 5 },
];
const stage = { shape: 'THRUST', x: 50, y: 10, width: 30, height: 8 };
const put = await api('PUT', `/v1/organizations/${ORG}/venues/${venue.json.id}/zones`, { stage, zones });
step('configure zones (GRID, ARC, GRID rotated 90, TABLE, STANDING)', { status: put.status, inserted: put.json?.inserted, err: put.json?.code ?? put.text });
const plan = await api('GET', `/v1/organizations/${ORG}/venues/${venue.json.id}/floor-plan`);
const planZones = plan.json?.zones ?? [];
step('admin floor plan', {
  status: plan.status, stageEcho: plan.json?.stage, zoneCount: planZones.length,
  seatsPerZone: Object.fromEntries(planZones.map((z) => [z.zoneCode ?? z.code, z.seats?.length])),
  expected: { VIP: 24, ARC: 48, WING: 30, TBL: 24, GA: 0 },
  distinctPositionsPerZone: Object.fromEntries(planZones.map((z) => [z.zoneCode ?? z.code, new Set((z.seats ?? []).map((s) => `${s.x.toFixed(2)},${s.y.toFixed(2)}`)).size])),
});

// 2. Sự kiện + 2 suất cùng địa điểm + hạng vé mỗi khu + publish
const ev = await api('POST', `/v1/organizations/${ORG}/events`, { venueId: venue.json.id, title: `QA-AUDIT Seat map ${stamp}`, category: 'khac', summary: 'Dữ liệu kiểm thử audit — sẽ gỡ' });
step('create event', { status: ev.status, id: ev.json?.id, slug: ev.json?.slug, err: ev.json?.code });
const now = Date.now(); const iso = (d) => new Date(now + d * 86400000).toISOString();
for (const d of [20, 21]) {
  const s = await api('POST', `/v1/organizations/${ORG}/events/${ev.json.id}/sessions`, { startsAt: iso(d), endsAt: iso(d + 0.1), salesOpenAt: iso(-1), salesCloseAt: iso(d - 0.5) });
  step(`create session +${d}d`, { status: s.status, err: s.json?.code });
}
const detail = await api('GET', `/v1/organizations/${ORG}/events/${ev.json.id}`);
const sessions = detail.json.sessions ?? [];
const venueZones = (await api('GET', `/v1/organizations/${ORG}/venues`)).json.find((v) => v.id === venue.json.id).zones;
let price = 100000;
for (const s of sessions) for (const z of venueZones) {
  const tt = await api('POST', `/v1/organizations/${ORG}/events/${ev.json.id}/sessions/${s.id}/ticket-types`, { venueZoneId: z.id, name: `QA ${z.zoneCode}`, priceVnd: (price += 10000) });
  if (tt.status >= 300) step('ticket type error', { status: tt.status, err: tt.json?.code, detail: tt.json?.detail });
}
const pub = await api('POST', `/v1/organizations/${ORG}/events/${ev.json.id}/publish`);
step('publish', { status: pub.status, err: pub.json?.code, detail: pub.json?.detail });

// 3. Inventory đã materialize: so khớp từng ghế với catalog
await sleep(4000);
const maps = [];
for (const s of sessions) maps.push((await api('GET', `/v1/sessions/${s.id}/seats`, null, TC)).json);
const planSeats = new Map(); for (const z of planZones) for (const s of z.seats ?? []) planSeats.set(s.seatCode, s);
const inv = maps[0];
const mismatches = (inv?.seats ?? []).filter((s) => { const p = planSeats.get(s.seatCode); return !p || Math.abs(p.x - s.posX) > 0.01 || Math.abs(p.y - s.posY) > 0.01; }).length;
step('inventory vs catalog', {
  sessions: sessions.length, seatedInInventory: inv?.seats?.length, seatedInPlan: planSeats.size, coordinateMismatches: mismatches,
  standing: inv?.standingZones?.map((z) => ({ zone: z.zoneCode, capacity: z.capacity })),
  perZone: Object.fromEntries(Object.entries((inv?.seats ?? []).reduce((a, s) => ((a[s.zoneCode] = (a[s.zoneCode] ?? 0) + 1), a), {}))),
  pricesPerZoneSession1: Object.fromEntries((inv?.seats ?? []).map((s) => [s.zoneCode, s.priceVnd])),
});
const pubPlan = await api('GET', `/v1/events/${ev.json.slug}/floor-plan`, null, TC);
step('public floor plan = admin floor plan', { status: pubPlan.status, sameZones: JSON.stringify(pubPlan.json?.zones?.map((z) => [z.zoneCode, z.seats?.length])) === JSON.stringify(planZones.map((z) => [z.zoneCode, z.seats?.length])) });

// 4. Hai suất cùng địa điểm có trạng thái độc lập
if (maps.length === 2 && maps[0]?.seats?.length) {
  const code = maps[0].seats[0].seatCode;
  const h = await api('POST', `/v1/sessions/${sessions[0].id}/holds`, { seatIds: [maps[0].seats[0].id] }, TC);
  const s1 = (await api('GET', `/v1/sessions/${sessions[0].id}/seats`, null, TC)).json.seats.find((s) => s.seatCode === code).status;
  const s2 = (await api('GET', `/v1/sessions/${sessions[1].id}/seats`, null, TC)).json.seats.find((s) => s.seatCode === code).status;
  step('independent session state', { seatCode: code, hold: h.status, session1: s1, session2: s2 });

  // 5. Sửa sơ đồ khi đã mở bán / có người giữ chỗ
  const edit = await api('PUT', `/v1/organizations/${ORG}/venues/${venue.json.id}/zones`, { stage, zones: zones.map((z) => (z.zoneCode === 'VIP' ? { ...z, rowCount: 1 } : z)) });
  step('edit layout after publish (VIP 3 rows -> 1)', { status: edit.status, code: edit.json?.code, detail: edit.json?.detail });
  const seatsAfter = (await api('GET', `/v1/sessions/${sessions[0].id}/seats`, null, TC)).json.seats.filter((s) => s.zoneCode === 'VIP').length;
  step('VIP seats still in inventory', { count: seatsAfter });
  if (h.json?.holdId) await api('DELETE', `/v1/holds/${h.json.holdId}`, null, TC);
}

// 6. Dọn dẹp
const un = await api('POST', `/v1/organizations/${ORG}/events/${ev.json.id}/unpublish`);
const del = await api('DELETE', `/v1/organizations/${ORG}/events/${ev.json.id}`);
const cancel = del.status >= 300 ? await api('POST', `/v1/organizations/${ORG}/events/${ev.json.id}/cancel`) : null;
step('cleanup', { unpublish: un.status, unpublishErr: un.json?.code, delete: del.status, deleteErr: del.json?.code, cancel: cancel?.status, cancelErr: cancel?.json?.code });
out.ids = { venue: venue.json.id, event: ev.json.id, slug: ev.json.slug, sessions: sessions.map((s) => s.id) };
console.log(JSON.stringify(out, null, 2));
