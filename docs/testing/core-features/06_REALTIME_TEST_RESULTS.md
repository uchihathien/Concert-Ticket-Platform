# 06 — Kết quả kiểm thử realtime

## Kiểu cơ chế

Hệ thống dùng **Hybrid**:

- WebSocket (`realtime-gateway`, cổng 8100) đẩy **số version**. Client nhận version rồi GET lại sơ đồ kèm ETag.
- Poll dự phòng:
  - **5 s** khi mất WebSocket;
  - **30 s** khi đang nối.
- Web và mobile dùng **chung một mã client**: `packages/ts-sdk/src/realtime/seat-availability.ts`.

## Script và bằng chứng

| Script | Bằng chứng |
|---|---|
| `scripts/live-core.mjs` (mục H, I, J) | `evidence/live-core.json` |
| `scripts/realtime-latency.mjs` | `evidence/realtime-latency.json` |
| `scripts/sdk-client-realtime.mjs` (chạy **mã client thật** của web và mobile trong Node 26) | `evidence/sdk-client-realtime.json` |
| Unit test client | `evidence/ts-sdk-seat-availability-test.log` (9/9 PASS) |

## Test case

| Test Case ID | Requirement ID | Preconditions | Test Data | Test Steps | Expected Result | Actual Result | Evidence | Status |
|---|---|---|---|---|---|---|---|---|
| TC-RT-01 | RQ-RT-01 | 2 client WebSocket A, B theo dõi suất QA 0001 | 30 lần giữ ghế | Giữ ghế, chờ sự kiện có `version ≥ availabilityVersion` của response | Cả A và B nhận sự kiện | 60/60 sự kiện. Độ trễ tính từ lúc gửi request: avg 141 ms, p50 140, p95 147, max 264. Tính từ lúc nhận response: avg 123, p95 131. | `realtime-latency.json` | PASS |
| TC-RT-02 | RQ-RT-01 | như trên | — | Nhận sự kiện rồi GET sơ đồ, đến khi "giao diện sẵn sàng" | Dưới 1 s | avg 160 ms, p95 206 ms (tính từ lúc gửi lệnh giữ) | `realtime-latency.json` → `uiReadyFromRequestSentMs` | PASS |
| TC-RT-03 | RQ-RT-01, RQ-RT-04 | Client "web" và client "mobile" dùng `subscribeSeatAvailability` thật | Customer giữ ghế, nhả; organizer giữ cùng ghế | Đo tới khi trạng thái ghế trong bản sơ đồ của từng client đổi | Cả hai thấy HELD → AVAILABLE → HELD | web 169 / 187 / 171 ms; mobile 169 / 181 / 171 ms | `sdk-client-realtime.json` | PASS |
| TC-RT-04 | RQ-RT-01 | TC-RT-03 | Customer giữ ghế mà organizer đang giữ | — | 409 | 409 | như trên | PASS |
| TC-RT-05 | RQ-RT-01 | Live, TTL 60 s | 1 hold để hết hạn | Chờ | Sự kiện sau khi worker nhả | Sự kiện tới sau 9,6 s quá hạn (worker chạy mỗi 10 s); GET thấy AVAILABLE | `live-core.json` → `J_ttl` | PASS |
| TC-RT-06 | RQ-RT-01 | Live | Thanh toán thành công → SOLD | — | Sự kiện khi chốt bán | Không chạy live, vì payOS không có sandbox. Mã nguồn: `SettleReservationHandler` bump version và publish (cùng cơ chế). | — | NOT VERIFIED (live) |
| TC-RT-07 | RQ-RT-01 | — | Chuyển trạng thái AVAILABLE / HELD / RESERVED / SOLD / BLOCKED | Đối chiếu enum với cách client tô màu | Mọi trạng thái được vẽ | DB `ck_seat_status`; mobile `SEAT_COLORS` (RESERVED vẽ như HELD, BLOCKED xám tối); web như mobile | `V0100__inventory.sql:89`; `FloorPlanPreview.tsx` | PASS |
| TC-RT-08 | RQ-RT-02 | Client D theo dõi rồi ngắt kết nối | Giữ ghế trong lúc D offline | Nối lại | Sự kiện lúc offline không được phát lại; GET khi nối lại cho đúng trạng thái | 0 sự kiện trong lúc offline; sau khi nối lại, GET thấy HELD | `live-core.json` → `I_lateJoinReconnect`; `sdk-client-realtime.json` bước 5 | PASS (có ghi chú BUG-09) |
| TC-RT-09 | RQ-RT-02 | Mã client | — | Đọc `subscribeSeatAvailability` | Tự nối lại | Backoff 1 s → 2 → 4 … 30 s; trong lúc mất kết nối thì poll 5 s | `seat-availability.ts:58-74`; `inventory.ts:69` | PASS |
| TC-RT-10 | RQ-RT-01 | 20 lần giữ ghế song song | — | Đếm sự kiện | Gộp sự kiện; version tăng đơn điệu; sự kiện cuối = version mới nhất | 20 lần giữ → **1** sự kiện, version 1053 = version lớn nhất. Client web thấy dãy 1103→1109 tăng đơn điệu. | `realtime-latency.json` → `burst`; `sdk-client-realtime.json` | PASS |
| TC-RT-11 | RQ-RT-01 | — | Sự kiện trùng hoặc sai thứ tự | Phân tích mã và unit test | Idempotent | Message chỉ kích hoạt GET lại; nội dung lấy từ server (ETag), nên sự kiện trùng hoặc cũ chỉ gây thêm một lần GET (thường trả 304). Unit test: lọc sai suất, message hỏng, nối lại. | `ts-sdk-seat-availability-test.log` 9/9 | PASS |
| TC-RT-12 | RQ-RT-03 | Client C theo dõi suất 0002 | 70+ thay đổi ở suất 0001 | — | C không nhận gì | 0 sự kiện | `live-core.json` → `H_realtime.crossSessionEventsOnC = 0`; `realtime-latency.json` | PASS |
| TC-RT-13 | RQ-RT-01 | Client vào sau khi ghế đã bị giữ | — | Nối, rồi GET | Thấy HELD | HELD | `I_lateJoinReconnect.lateJoinerSeesHeld` | PASS |
| TC-RT-14 | RQ-RT-04 | Mobile trên **điện thoại thật** / APK, API qua ngrok | — | Client suy ra `wss://<api-host>:8100`; thử nối | Nối được realtime | **Không nối được.** `wss://…ngrok-free.dev:8100` lỗi sau 2,7 s; `wss://…/ws/...` qua cổng 443 cũng lỗi, vì gateway không route `/ws`. ⇒ Mobile thật **chỉ poll 5 s**. | lệnh `node` trong phiên audit; `seat-availability.ts:105-112` | **FAIL → BUG-02** |
| TC-RT-15 | RQ-RT-04 | Cấu hình production | — | Đọc `deploy/nginx/nexaticket.conf`, `deploy/compose/prod.yml` | Có đường vào WebSocket | Nginx không có `location /ws`; không có host cho realtime; realtime-gateway không publish cổng; không đặt `NEXT_PUBLIC_REALTIME_URL` / `EXPO_PUBLIC_REALTIME_URL` ⇒ production web và mobile **chỉ poll 5 s** | `nexaticket.conf:29-245`; `prod.yml:341-354` | **FAIL → BUG-02** |
| TC-RT-16 | RQ-RT-04 | Web UI thật (Chrome qua Playwright), customer đăng nhập; organizer là client thứ hai qua API. Chạy lại sau khi khởi động lại tunnel (ENV-01 đã xử lý). | Suất IDECAF, khu B, 5 vòng | Organizer giữ 1 ghế; đo tới khi trang GET lại sơ đồ và chữ "còn N" đổi; nhả ghế. Thêm 1 lần: tắt mạng trình duyệt, giữ ghế, bật mạng lại. | Giao diện cập nhật dưới 1 s; sau khi có mạng lại thì tự đúng | Trang mở WebSocket `ws://localhost:8100/ws/sessions/…`. Giao diện đổi sau **297 / 175 / 112 / 113 / 137 ms**. Sau khi bật mạng lại, giao diện đúng sau 118 ms. Mọi ghế đã nhả; suất IDECAF vẫn 226 / 1 / 53. | `evidence/web-realtime-e2e.json` | PASS |
| TC-RT-17 | RQ-RT-01 | Mã `ExpireHoldsJob` | — | Đọc mã | Publish sau commit như các handler khác | Publish và xoá khoá Redis **trong** giao dịch (trước commit). Client có thể GET trước commit, thấy bản cũ, và phải chờ lần poll 30 s. Không tái hiện được trong đợt đo (sự kiện tới sau khi DB đã AVAILABLE). | `ExpireHoldsJob.java:65-68` | PARTIAL → BUG-03 (chưa tái hiện) |

## Đánh giá theo polling 5 s

Trường hợp mất WebSocket (BUG-02), mỗi client poll 5 s:

| Chỉ số | Giá trị |
|---|---|
| Độ trễ cập nhật tối đa | Khoảng 5 s + thời gian GET |
| Độ trễ trung bình | Khoảng 2,5 s |
| Hệ quả | Trong cửa sổ đó, khách có thể bấm vào khu đã hết. Server vẫn từ chối đúng (409), nên **không gây bán trùng**, chỉ gây trải nghiệm xấu. |
| Tải hệ thống | Mỗi khách đang mở trang tạo 0,2 GET/s. ETag và 304 giảm băng thông nhưng không giảm số request. |

## Kết luận

- **Trên localhost:** realtime hoạt động đúng. Web và mobile đồng bộ trong khoảng 170 ms; giao diện web thật cập nhật trong 112–297 ms. Sự kiện cô lập theo suất, có gộp, phục hồi khi nối lại.
- **Trên điện thoại thật và trong cấu hình production:** đường WebSocket không đi được ra ngoài, nên hệ thống **thực chất chỉ poll 5 s**.
