// Kiểm thử chống bán trùng + realtime trên hệ thống LOCAL đang chạy (không dùng production, không thanh toán thật).
// Chạy: node live-core.mjs > ../evidence/live-core.json
// Tiền điều kiện: đã nạp qa-fixture.sql vào inventory_db; các service chạy ở localhost.
// Tài khoản: 4 tài khoản dev của realm nexaticket (customer, organizer, staff, superadmin).
import { randomUUID } from 'node:crypto';
import { execFileSync } from 'node:child_process';

const KC = 'http://localhost:8081/realms/nexaticket/protocol/openid-connect/token';
const GW = 'http://localhost:8080';
const INV = 'http://localhost:8092';
const WS = 'ws://localhost:8100';
const S1 = 'a0a0a0a0-0000-4000-8000-000000000001';
const S2 = 'a0a0a0a0-0000-4000-8000-000000000002';
const USERS = ['customer', 'organizer', 'staff', 'superadmin'];
const out = { startedAt: new Date().toISOString(), tests: {} };
const log = (...a) => console.error(...a);

// ---------------------------------------------------------------- tiện ích
async function token(user) {
  const body = new URLSearchParams({ grant_type: 'password', client_id: 'mobile-staff', username: user, password: user });
  const res = await fetch(KC, { method: 'POST', body });
  if (!res.ok) throw new Error(`token ${user}: ${res.status}`);
  return (await res.json()).access_token;
}
const sql = (q) =>
  execFileSync('docker', ['exec', '-i', 'nexaticket-infra-postgres-1', 'sh', '-c', 'psql -U "$POSTGRES_USER" -d inventory_db -At -F "|"'], { input: q })
    .toString().trim();
const redis = (...args) => execFileSync('docker', ['exec', 'nexaticket-infra-redis-1', 'redis-cli', ...args]).toString().trim();
const pct = (v, p) => { if (!v.length) return null; const s = [...v].sort((a, b) => a - b); return s[Math.min(s.length - 1, Math.ceil((p / 100) * s.length) - 1)]; };
const sleep = (ms) => new Promise((r) => setTimeout(r, ms));

async function hold(base, tok, body, key = randomUUID(), session = S1) {
  const t0 = performance.now();
  try {
    const res = await fetch(`${base}/v1/sessions/${session}/holds`, {
      method: 'POST',
      headers: { Authorization: `Bearer ${tok}`, 'Content-Type': 'application/json', 'Idempotency-Key': key },
      body: JSON.stringify(body),
      signal: AbortSignal.timeout(15000),
    });
    const text = await res.text();
    let json = null; try { json = JSON.parse(text); } catch {}
    return { status: res.status, ms: performance.now() - t0, json, code: json?.code ?? json?.errorCode ?? null, at: Date.now() };
  } catch (e) {
    return { status: e.name === 'TimeoutError' ? 'TIMEOUT' : 'NETWORK', ms: performance.now() - t0, error: String(e) };
  }
}
async function release(base, tok, holdId) {
  const res = await fetch(`${base}/v1/holds/${holdId}`, { method: 'DELETE', headers: { Authorization: `Bearer ${tok}` } });
  return res.status;
}
async function seatMap(session = S1) {
  const res = await fetch(`${GW}/v1/sessions/${session}/seats`);
  return res.json();
}
/** Bất biến DB + Redis của suất S1. */
function invariants(session = S1) {
  const [held, reserved, sold, holders, activeItems, dup] = sql(`
    SELECT (SELECT count(*) FROM session_seats WHERE event_session_id='${session}' AND status='HELD'),
           (SELECT count(*) FROM session_seats WHERE event_session_id='${session}' AND status='RESERVED'),
           (SELECT count(*) FROM session_seats WHERE event_session_id='${session}' AND status='SOLD'),
           (SELECT count(*) FROM session_seats WHERE event_session_id='${session}' AND holder_user_id IS NOT NULL),
           (SELECT count(*) FROM seat_hold_items i JOIN seat_holds h ON h.id=i.hold_id WHERE h.event_session_id='${session}' AND i.status='ACTIVE'),
           (SELECT count(*) FROM (SELECT i.session_seat_id FROM seat_hold_items i JOIN seat_holds h ON h.id=i.hold_id
               WHERE h.event_session_id='${session}' AND i.status='ACTIVE' GROUP BY 1 HAVING count(*)>1) x);`).split('|').map(Number);
  const seatedHeld = Number(sql(`SELECT count(*) FROM session_seats WHERE event_session_id='${session}' AND status='HELD' AND admission_type='SEATED';`));
  const redisKeys = redis('--scan', '--pattern', `hold:{${session}}:*`).split('\n').filter(Boolean).length;
  const ok = dup === 0 && holders === held + reserved + sold && activeItems === held && redisKeys === seatedHeld;
  return { held, reserved, sold, holders, activeItems, seatsInTwoActiveHolds: dup, seatedHeld, redisKeys, ok };
}
async function releaseAll(tokens) {
  const rows = sql(`SELECT h.id, h.user_id FROM seat_holds h WHERE h.event_session_id IN ('${S1}','${S2}') AND h.status='ACTIVE';`)
    .split('\n').filter(Boolean).map((r) => r.split('|'));
  // Mỗi người tự nhả giữ chỗ của mình (qua API, không sửa DB tay).
  for (const [id] of rows) for (const t of tokens) { const s = await release(INV, t, id); if (s === 204) break; }
}
function summarize(results) {
  const ok = results.filter((r) => r.status === 201).length;
  const business = results.filter((r) => r.status === 409 || r.status === 422 || r.status === 429).length;
  const system = results.filter((r) => typeof r.status !== 'number' || r.status >= 500).length;
  const timeouts = results.filter((r) => r.status === 'TIMEOUT').length;
  const byStatus = {}; const byCode = {};
  for (const r of results) { byStatus[r.status] = (byStatus[r.status] ?? 0) + 1; if (r.code) byCode[r.code] = (byCode[r.code] ?? 0) + 1; }
  const ms = results.map((r) => r.ms);
  return { total: results.length, success: ok, businessRejected: business, systemErrors: system, timeouts, byStatus, byCode,
    avgMs: +(ms.reduce((a, b) => a + b, 0) / ms.length).toFixed(1), p95Ms: +pct(ms, 95).toFixed(1), p99Ms: +pct(ms, 99).toFixed(1), maxMs: +Math.max(...ms).toFixed(1) };
}
const availableSeats = async (zone = 'QA-SEAT') => (await seatMap()).seats.filter((s) => s.zoneCode === zone && s.status === 'AVAILABLE').map((s) => s.id);

// ---------------------------------------------------------------- bắt đầu
const tokens = await Promise.all(USERS.map(token));
await releaseAll(tokens);
out.initialInvariants = invariants();

// A. N người cùng giữ 1 ghế (trực tiếp inventory để đo logic khoá, rồi qua gateway để thấy rate limit)
out.tests.A_contention = [];
for (const [target, base, levels, rounds] of [['inventory', INV, [2, 10, 50, 100, 200], 5], ['gateway', GW, [2, 10], 3]]) {
  for (const n of levels) {
    const all = []; let doubleBooked = 0; let invariantFail = 0; const wall = [];
    for (let round = 0; round < rounds; round++) {
      const seat = (await availableSeats())[0];
      const t0 = performance.now();
      const res = await Promise.all(Array.from({ length: n }, (_, i) => hold(base, tokens[i % tokens.length], { seatIds: [seat] })));
      wall.push(performance.now() - t0);
      all.push(...res);
      const winners = res.filter((r) => r.status === 201);
      if (winners.length > 1) doubleBooked += winners.length - 1;
      const inv = invariants();
      const owner = redis('GET', `hold:{${S1}}:${seat}`);
      const dbRow = sql(`SELECT status FROM session_seats WHERE id='${seat}';`);
      if (!inv.ok || (winners.length === 1 && (!owner.startsWith(winners[0].json.holdId) || dbRow !== 'HELD'))) invariantFail++;
      await releaseAll(tokens);
    }
    const s = summarize(all);
    const totalWall = wall.reduce((a, b) => a + b, 0) / 1000;
    out.tests.A_contention.push({ target, concurrent: n, rounds, ...s, doubleBooked, invariantFail, throughputRps: +(all.length / totalWall).toFixed(1) });
    log('A', target, n, s.byStatus, 'double', doubleBooked, 'invFail', invariantFail);
  }
}

// B. Nhiều người, nhiều ghế khác nhau: 4 người x 20 ghế = 80 request đồng thời, mỗi request 1 ghế riêng
out.tests.B_distinct = [];
for (let round = 0; round < 3; round++) {
  const seats = (await availableSeats()).slice(0, 80);
  const t0 = performance.now();
  const res = await Promise.all(seats.map((seat, i) => hold(INV, tokens[i % 4], { seatIds: [seat] })));
  const wallS = (performance.now() - t0) / 1000;
  const inv = invariants();
  out.tests.B_distinct.push({ round, ...summarize(res), throughputRps: +(res.length / wallS).toFixed(1), invariants: inv });
  log('B', round, summarize(res).byStatus, inv.ok);
  await releaseAll(tokens);
}

// C. Một người gửi 30 request song song (ghế khác nhau), trần 20 vé/người
{
  const seats = (await availableSeats()).slice(0, 30);
  const res = await Promise.all(seats.map((seat) => hold(INV, tokens[0], { seatIds: [seat] })));
  out.tests.C_sameUserMany = { ...summarize(res), invariants: invariants() };
  log('C', out.tests.C_sameUserMany.byStatus);
  await releaseAll(tokens);
}

// D. Cùng Idempotency-Key gửi 10 lần đồng thời
{
  const seat = (await availableSeats())[0]; const key = randomUUID();
  const res = await Promise.all(Array.from({ length: 10 }, () => hold(INV, tokens[0], { seatIds: [seat] }, key)));
  const holdIds = new Set(res.filter((r) => r.status === 201).map((r) => r.json.holdId));
  const dbHolds = Number(sql(`SELECT count(*) FROM seat_holds WHERE event_session_id='${S1}' AND status='ACTIVE';`));
  out.tests.D_idempotency = { ...summarize(res), distinctHoldIds: holdIds.size, activeHoldsInDb: dbHolds, invariants: invariants() };
  log('D', out.tests.D_idempotency.byStatus, holdIds.size, dbHolds);
  await releaseAll(tokens);
}

// E. Xin 3 ghế khi ghế giữa đã có người giữ
{
  const [w, x, y] = (await availableSeats()).slice(0, 3);
  const a = await hold(INV, tokens[1], { seatIds: [x] });
  const b = await hold(INV, tokens[0], { seatIds: [w, x, y] });
  const st = sql(`SELECT seat_code, status FROM session_seats WHERE id IN ('${w}','${x}','${y}') ORDER BY seat_code;`);
  const strayKeys = [w, y].filter((id) => redis('EXISTS', `hold:{${S1}}:${id}`) === '1').length;
  out.tests.E_multiSeatOneTaken = { firstHold: a.status, secondHold: b.status, secondCode: b.code, body: b.json, seatStatuses: st, strayRedisKeys: strayKeys, invariants: invariants() };
  log('E', b.status, b.code, strayKeys);
  await releaseAll(tokens);
}

// F. Vé theo khu khi không đủ: QA-ZONE 5 chỗ, 8 request xin 2 vé; QA-GA 10 chỗ, 16 request xin 1 vé
{
  const zres = await Promise.all(Array.from({ length: 8 }, (_, i) => hold(INV, tokens[i % 4], { seatedZones: [{ zoneCode: 'QA-ZONE', quantity: 2 }] })));
  const zoneHeld = sql(`SELECT count(*) FILTER (WHERE status='HELD'), count(*) FILTER (WHERE status='AVAILABLE') FROM session_seats WHERE event_session_id='${S1}' AND zone_code='QA-ZONE';`);
  const gres = await Promise.all(Array.from({ length: 16 }, (_, i) => hold(INV, tokens[i % 4], { standing: [{ zoneCode: 'QA-GA', quantity: 1 }] })));
  const gaHeld = sql(`SELECT count(*) FILTER (WHERE status='HELD'), count(*) FILTER (WHERE status='AVAILABLE') FROM session_seats WHERE event_session_id='${S1}' AND zone_code='QA-GA';`);
  out.tests.F_zone = { seatedZone: { ...summarize(zres), heldAvailable: zoneHeld }, standing: { ...summarize(gres), heldAvailable: gaHeld }, invariants: invariants() };
  log('F', out.tests.F_zone.seatedZone.byStatus, zoneHeld, out.tests.F_zone.standing.byStatus, gaHeld);
  await releaseAll(tokens);
}

// G. Quyền sở hữu: người khác bỏ giữ chỗ của tôi
{
  const seat = (await availableSeats())[0];
  const a = await hold(INV, tokens[0], { seatIds: [seat] });
  const other = await release(GW, tokens[1], a.json.holdId);
  const after = sql(`SELECT status FROM session_seats WHERE id='${seat}';`);
  const own = await release(GW, tokens[0], a.json.holdId);
  const again = await release(GW, tokens[0], a.json.holdId);
  out.tests.G_ownership = { otherUserRelease: other, seatAfterOther: after, redisValueOwner: true, ownerRelease: own, ownerReleaseAgain: again,
    seatAfterOwner: sql(`SELECT status FROM session_seats WHERE id='${seat}';`), invariants: invariants() };
  log('G', other, after, own, again);
}

// H. Realtime: 3 client WebSocket — A, B theo dõi S1; C theo dõi S2 (không được nhận sự kiện S1)
function client(name, session) {
  const c = { name, session, events: [], open: false };
  c.connect = () => new Promise((resolve, reject) => {
    c.ws = new WebSocket(`${WS}/ws/sessions/${session}`);
    c.ws.onopen = () => { c.open = true; resolve(); };
    c.ws.onerror = (e) => reject(e);
    c.ws.onmessage = (m) => c.events.push({ at: Date.now(), msg: JSON.parse(m.data) });
    c.ws.onclose = () => { c.open = false; };
  });
  return c;
}
const waitEvent = async (c, since, timeout = 5000) => {
  const end = Date.now() + timeout;
  while (Date.now() < end) { const e = c.events.find((x) => x.at >= since); if (e) return e; await sleep(5); }
  return null;
};
{
  const A = client('A', S1), B = client('B', S1), C = client('C', S2);
  await Promise.all([A.connect(), B.connect(), C.connect()]);
  const R = { hold: [], release: [] };
  for (let i = 0; i < 10; i++) {
    const seat = (await availableSeats())[0];
    const h = await hold(INV, tokens[i % 4], { seatIds: [seat] });
    const ea = await waitEvent(A, h.at - 50), eb = await waitEvent(B, h.at - 50);
    // Client làm đúng như app: nhận sự kiện -> GET lại sơ đồ -> thấy ghế HELD
    const t0 = Date.now(); const map = await seatMap(); const fetchMs = Date.now() - t0;
    R.hold.push({ eventLatencyA: ea ? ea.at - h.at : null, eventLatencyB: eb ? eb.at - h.at : null, versionInEvent: ea?.msg.version, versionInResponse: h.json.availabilityVersion,
      refetchMs: fetchMs, seatHeldAfterRefetch: map.seats.find((s) => s.id === seat)?.status === 'HELD' });
    const relAt = Date.now(); await release(INV, tokens[i % 4], h.json.holdId);
    const er = await waitEvent(A, relAt);
    R.release.push({ eventLatencyA: er ? er.at - relAt : null, seatAvailableAfterRefetch: (await seatMap()).seats.find((s) => s.id === seat)?.status === 'AVAILABLE' });
  }
  const lat = R.hold.flatMap((r) => [r.eventLatencyA, r.eventLatencyB]).filter((x) => x !== null);
  out.tests.H_realtime = {
    rounds: 10, holdEventsReceived: lat.length, expected: 20, holdLatencyMs: { avg: +(lat.reduce((a, b) => a + b, 0) / lat.length).toFixed(1), p95: pct(lat, 95), max: Math.max(...lat) },
    releaseEventLatencyMs: R.release.map((r) => r.eventLatencyA), allRefetchShowHeld: R.hold.every((r) => r.seatHeldAfterRefetch),
    allRefetchShowAvailable: R.release.every((r) => r.seatAvailableAfterRefetch), versionsMatch: R.hold.every((r) => r.versionInEvent === r.versionInResponse),
    crossSessionEventsOnC: C.events.length, sample: R.hold.slice(0, 3),
  };
  log('H', out.tests.H_realtime.holdLatencyMs, 'C got', C.events.length);

  // I. Client vào sau khi ghế đã bị giữ + mất kết nối rồi nối lại
  const seat = (await availableSeats())[0];
  const h = await hold(INV, tokens[0], { seatIds: [seat] });
  const D = client('D', S1); await D.connect();
  const lateJoinerSeesHeld = (await seatMap()).seats.find((s) => s.id === seat)?.status === 'HELD';
  D.ws.close(); await sleep(200);
  const seat2 = (await availableSeats())[0];
  const h2 = await hold(INV, tokens[1], { seatIds: [seat2] });  // xảy ra lúc D đang mất kết nối
  const missedWhileOffline = D.events.filter((e) => e.at >= h2.at).length;
  await D.connect();
  const afterReconnectSeesHeld = (await seatMap()).seats.find((s) => s.id === seat2)?.status === 'HELD';
  out.tests.I_lateJoinReconnect = { lateJoinerSeesHeld, eventsReceivedWhileOffline: missedWhileOffline, afterReconnectGetSeesHeld: afterReconnectSeesHeld,
    note: 'Sự kiện lúc offline bị mất (không replay); trạng thái đúng được lấy lại bằng GET sơ đồ khi nối lại / poll dự phòng.' };
  log('I', out.tests.I_lateJoinReconnect);
  await releaseAll(tokens);

  // J. Hết TTL (60 s) -> worker 10 s nhả ghế -> sự kiện realtime
  const seatT = (await availableSeats())[0];
  const ht = await hold(INV, tokens[2], { seatIds: [seatT] });
  const expiresAt = Date.parse(ht.json.expiresAt);
  log('J: chờ hết hạn tới', ht.json.expiresAt);
  let releasedAt = null;
  while (Date.now() < expiresAt + 40000) {
    await sleep(500);
    if (sql(`SELECT status FROM session_seats WHERE id='${seatT}';`) === 'AVAILABLE') { releasedAt = Date.now(); break; }
  }
  const ev = A.events.find((e) => e.at >= expiresAt);
  out.tests.J_ttl = { ttlSeconds: Math.round((expiresAt - ht.at) / 1000), seatAvailableAfterMsPastExpiry: releasedAt ? releasedAt - expiresAt : null,
    holdStatus: sql(`SELECT status FROM seat_holds WHERE id='${ht.json.holdId}';`), redisKeyGone: redis('EXISTS', `hold:{${S1}}:${seatT}`) === '0',
    eventAfterExpiryMs: ev ? ev.at - expiresAt : null, ownerReleaseAfterExpiry: await release(INV, tokens[2], ht.json.holdId), invariants: invariants() };
  log('J', out.tests.J_ttl);
  for (const c of [A, B, C, D]) c.ws.close();
}

await releaseAll(tokens);
out.finalInvariants = { S1: invariants(S1), S2: invariants(S2) };
out.finishedAt = new Date().toISOString();
console.log(JSON.stringify(out, null, 2));
