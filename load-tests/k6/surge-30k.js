// Đợt mở bán "30.000 người cùng vào": tải tăng theo BẬC, mỗi bậc giữ một tốc độ request cố định.
//
//   k6 run -e TOKENS_FILE=tokens.txt -e SESSION_ID=<suất đang mở bán> load-tests/k6/surge-30k.js
//   k6 run -e TOKENS_FILE=tokens.txt -e STEPS=50,200,800 -e STEP_DUR=60s load-tests/k6/surge-30k.js
//
// Vì sao tốc độ đến (arrival-rate) chứ không phải 30.000 VU: một VU k6 tốn vài MB, 30.000 VU là hàng
// chục GB — máy chạy k6 sẽ sập trước hệ thống. Người dùng thật cũng không bắn liên tục: một người đang
// xem sơ đồ ghế bấm khoảng 10 giây một lần. Vậy 30.000 người đồng thời ≈ 3.000 request/giây, và đó là
// bậc cuối mặc định. Mô hình mở (open model) còn có một ưu điểm quan trọng: khi hệ thống chậm, k6 KHÔNG
// tự giảm tải theo (khác ramping-vus), nên thấy được hệ thống gãy thế nào khi khách vẫn tiếp tục kéo vào.
//
// Mỗi lượt lặp là MỘT hành động của một người dùng ngẫu nhiên trong 30.000 người:
//   35% xem sơ đồ ghế · 20% danh sách/tìm kiếm · 15% chi tiết sự kiện · 30% giữ 1 ghế rồi nhả ngay.
// Người dùng ẩn danh mang X-Forwarded-For riêng (gateway tin 1 proxy, đúng như nginx production), nên
// rate limit 50 rps/IP áp theo từng người như ngoài đời, không dồn cả bài test vào một IP.
// Đặt SAME_IP=1 để thấy điều xảy ra khi mọi người dùng chung một IP (NAT, wifi sự kiện).
//
// Thành công = 2xx/3xx, hoặc 409 khi giữ ghế (ghế đã có người giữ — câu trả lời đúng, không phải lỗi).
// "Lỗi máy chủ" = 5xx hoặc không trả lời trong REQ_TIMEOUT. 429 đếm riêng: hệ thống tự vệ, không sập.

import http from 'k6/http';
import { check, fail } from 'k6';
import { Counter, Rate, Trend } from 'k6/metrics';
import { BASE_URL, authHeaders, guardTarget, loadTokens, pickOnSaleSession, uuid } from './lib/common.js';

const TOKENS = loadTokens();
const STEPS = (__ENV.STEPS || '50,100,200,400,800,1500,3000').split(',').map(Number);
const STEP_DUR = __ENV.STEP_DUR || '90s';
const GAP_S = 10; // nghỉ giữa hai bậc để hàng đợi của bậc trước xả hết, số đo không lẫn nhau
const USERS = Number(__ENV.USERS || 30000);
const MAX_VUS = Number(__ENV.MAX_VUS || 1200);
const TIMEOUT = __ENV.REQ_TIMEOUT || '10s';
// Tỉ lệ hành động, ví dụ MIX=list:50,detail:50 để đo riêng catalog. Mặc định như đầu tệp mô tả.
const MIX = (() => {
  const m = { seat: 35, list: 20, detail: 15, hold: 30 };
  if (__ENV.MIX) {
    for (const k of Object.keys(m)) m[k] = 0;
    for (const part of __ENV.MIX.split(',')) {
      const [k, w] = part.split(':');
      if (!(k in m)) fail(`MIX: không biết hành động ${k} (seat|list|detail|hold)`);
      m[k] = Number(w);
    }
  }
  const total = m.seat + m.list + m.detail + m.hold;
  return { seat: m.seat / total, list: (m.seat + m.list) / total, detail: (m.seat + m.list + m.detail) / total };
})();

const serverErrors = new Rate('server_errors');
const rateLimited = new Counter('rate_limited_429');
const holdsWon = new Counter('holds_won');
const holdsTaken = new Counter('holds_conflict_409');
const holdsOther4xx = new Counter('holds_other_4xx');
const actionTime = new Trend('action_duration', true);

function seconds(d) {
  const m = /^(\d+)(s|m)$/.exec(d);
  if (!m) fail(`STEP_DUR phải dạng 90s hoặc 2m, nhận ${d}`);
  return Number(m[1]) * (m[2] === 'm' ? 60 : 1);
}

const scenarios = {};
const thresholds = {
  // Hệ thống coi là "sập" ở một bậc khi quá 5% request ở bậc đó bị 5xx/timeout.
  server_errors: ['rate<0.05'],
};
let start = 0;
for (const rate of STEPS) {
  const step = `r${rate}`;
  scenarios[step] = {
    executor: 'constant-arrival-rate',
    rate,
    timeUnit: '1s',
    duration: STEP_DUR,
    startTime: `${start}s`,
    preAllocatedVUs: Math.min(Math.max(rate, 50), MAX_VUS),
    maxVUs: MAX_VUS,
    gracefulStop: '15s',
    tags: { step },
  };
  start += seconds(STEP_DUR) + GAP_S + 15;
  // Ngưỡng "giả" chỉ để k6 in số đo riêng cho từng bậc trong bản tóm tắt.
  thresholds[`http_req_duration{step:${step}}`] = ['p(95)<600000'];
  thresholds[`http_reqs{step:${step}}`] = ['count>=0'];
  thresholds[`server_errors{step:${step}}`] = ['rate<=1'];
  thresholds[`rate_limited_429{step:${step}}`] = ['count>=0'];
  thresholds[`dropped_iterations{scenario:${step}}`] = ['count>=0'];
  thresholds[`iterations{step:${step}}`] = ['count>=0'];
  for (const name of ['seat_map', 'events_list', 'event_detail', 'place_hold']) {
    thresholds[`http_req_duration{step:${step},name:${name}}`] = ['p(95)<600000'];
  }
}

export const options = {
  scenarios,
  thresholds,
  discardResponseBodies: true,
  summaryTrendStats: ['avg', 'med', 'p(90)', 'p(95)', 'p(99)', 'max'],
};

export function setup() {
  guardTarget();
  if (TOKENS.length < 10) fail('Cần ≥ 10 token (TOKENS_FILE) cho phần giữ chỗ.');
  const target = pickOnSaleSession();
  const map = http.get(`${BASE_URL}/v1/sessions/${target.sessionId}/seats`, { responseType: 'text' });
  if (map.status !== 200) fail(`Không đọc được sơ đồ ghế: ${map.status}`);
  const all = map.json('seats') || [];
  const seats = all.filter((s) => s.status === 'AVAILABLE').map((s) => s.id);
  if (seats.length < 100) fail(`Suất ${target.sessionId} chỉ còn ${seats.length} ghế trống`);
  return { ...target, seats, seatCount: all.length };
}

const QUERIES = ['', 'concert', 'rock', 'Hà Nội', 'jazz'];

function clientHeaders(userIdx) {
  if (__ENV.SAME_IP === '1') return { 'X-Forwarded-For': '203.0.113.7' };
  // 30.000 IP khác nhau trong 10.0.0.0/8 — mỗi người dùng một IP cố định.
  return { 'X-Forwarded-For': `10.${(userIdx >> 16) & 255}.${(userIdx >> 8) & 255}.${userIdx & 255}` };
}

function record(res, extraOk = []) {
  const ok = (res.status >= 200 && res.status < 400) || extraOk.includes(res.status);
  serverErrors.add(res.status === 0 || res.status >= 500);
  if (res.status === 429) rateLimited.add(1);
  return ok;
}

export default function (data) {
  const userIdx = Math.floor(Math.random() * USERS);
  const base = clientHeaders(userIdx);
  const roll = Math.random();
  const t0 = Date.now();

  if (roll < MIX.seat) {
    // Trình duyệt luôn gửi Accept-Encoding; thiếu dòng này là đo sơ đồ ghế không nén — sai thực tế.
    const res = http.get(`${BASE_URL}/v1/sessions/${data.sessionId}/seats`, {
      headers: { ...base, 'Accept-Encoding': 'gzip' },
      tags: { name: 'seat_map' },
      timeout: TIMEOUT,
    });
    check(res, { 'sơ đồ ghế 2xx/304': (r) => record(r) });
  } else if (roll < MIX.list) {
    const q = QUERIES[Math.floor(Math.random() * QUERIES.length)];
    const res = http.get(`${BASE_URL}/v1/events?size=20&query=${encodeURIComponent(q)}`, {
      headers: { ...base, 'Accept-Encoding': 'gzip' },
      tags: { name: 'events_list' },
      timeout: TIMEOUT,
    });
    check(res, { 'danh sách 200': (r) => record(r) });
  } else if (roll < MIX.detail) {
    const res = http.get(`${BASE_URL}/v1/events/${data.slug || __ENV.EVENT_SLUG}`, {
      headers: { ...base, 'Accept-Encoding': 'gzip' },
      tags: { name: 'event_detail' },
      timeout: TIMEOUT,
    });
    check(res, { 'chi tiết 200': (r) => record(r) });
  } else {
    // Người đã đăng nhập: rate limit của gateway tính theo người dùng, không theo IP.
    const token = TOKENS[userIdx % TOKENS.length];
    const seat = data.seats[Math.floor(Math.random() * data.seats.length)];
    const res = http.post(
      `${BASE_URL}/v1/sessions/${data.sessionId}/holds`,
      JSON.stringify({ seatIds: [seat] }),
      {
        headers: authHeaders(token, { ...base, 'Idempotency-Key': uuid() }),
        tags: { name: 'place_hold' },
        timeout: TIMEOUT,
        responseType: 'text',
      },
    );
    const ok = record(res, [409]);
    check(res, { 'giữ ghế 201/409': () => ok });
    if (res.status === 201) {
      holdsWon.add(1);
      // Nhả ngay: giữ cho số ghế trống ổn định suốt bài test, và đo luôn đường nhả.
      const rel = http.del(`${BASE_URL}/v1/holds/${res.json('holdId')}`, null, {
        headers: authHeaders(token, base),
        tags: { name: 'release_hold' },
        timeout: TIMEOUT,
      });
      check(rel, { 'nhả ghế 2xx': (r) => record(r) });
    } else if (res.status === 409) {
      holdsTaken.add(1);
    } else if (res.status >= 400 && res.status < 500 && res.status !== 429) {
      holdsOther4xx.add(1);
    }
  }
  actionTime.add(Date.now() - t0);
}

export function handleSummary(data) {
  const out = __ENV.SUMMARY_FILE || 'surge-30k-summary.json';
  return { [out]: JSON.stringify(data, null, 2), stdout: `\n(tóm tắt đầy đủ: ${out})\n` };
}
