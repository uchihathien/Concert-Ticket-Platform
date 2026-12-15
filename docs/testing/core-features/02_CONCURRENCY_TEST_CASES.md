# 02 — Bộ test case: chống bán trùng ghế

## Mã yêu cầu

| Mã | Yêu cầu |
|---|---|
| RQ-CC-01 | Không có hai khách cùng giữ hợp lệ một ghế trong cùng một suất |
| RQ-CC-02 | Không bán vượt sức chứa (khu ngồi theo số lượng, khu đứng) |
| RQ-CC-03 | Không phát hành vé trùng khi callback thanh toán lặp lại |
| RQ-CC-04 | Không mâu thuẫn trạng thái giữa đơn hàng, ghế và thanh toán |
| RQ-CC-05 | Giữ chỗ có thời hạn, tự nhả khi hết hạn hoặc khi huỷ |
| RQ-CC-06 | An toàn khi hạ tầng lỗi (Redis gián đoạn hoặc mất dữ liệu, backend restart) |
| RQ-CC-07 | Chỉ chủ giữ chỗ mới nhả được giữ chỗ đó |

## Môi trường kiểm thử

| Mã | Môi trường | Mô tả |
|---|---|---|
| ENV-IT | Integration test cô lập | Spring Boot + PostgreSQL 16 + Redis 7 qua Testcontainers, chạy trên **bản sao** mã nguồn. Worker hết hạn tắt; test tự gọi `runOnce()`. Mỗi kịch bản tranh chấp có dữ liệu mới và lặp 10 vòng. Script: [scripts/CoreFeaturesAuditIT.java](scripts/CoreFeaturesAuditIT.java). |
| ENV-LIVE | Hệ thống local đang chạy | Gateway :8080, inventory :8092, realtime :8100, Postgres và Redis Docker. Dữ liệu test riêng do [scripts/qa-fixture.sql](scripts/qa-fixture.sql) tạo: 2 suất QA `a0a0a0a0-…0001/0002`, mỗi suất 120 ghế `QA-SEAT`; suất 0001 có thêm khu `QA-ZONE` 5 chỗ và khu đứng `QA-GA` 10 chỗ; TTL 60 s; trần 20 vé/khách. Tài khoản test: 4 tài khoản dev `customer/organizer/staff/superadmin`. Script: [scripts/live-core.mjs](scripts/live-core.mjs). |

## Cách đảm bảo các request chạy đồng thời thật

- **ENV-IT:** `Concurrently.run()`. Mỗi việc có một luồng riêng. Mọi luồng gọi `ready.countDown()` rồi chờ chung chốt `go`; khi đủ cả mới bắn cùng lúc.
- **ENV-LIVE:** tạo đủ N promise `fetch` rồi `Promise.all`. undici không giới hạn số kết nối tới một origin.

## Bất biến được kiểm sau mỗi vòng

1. Số ghế HELD = số dòng `seat_hold_items` ACTIVE = số ghế có `holder_user_id` (trừ RESERVED/SOLD).
2. Không ghế nào nằm trong hai hold ACTIVE.
3. Số khoá Redis `hold:{session}:*` = số ghế đích danh đang HELD.
4. Giá trị khoá Redis = `holdId:userId` của đúng người thắng.

## Test case

| Test Case ID | Requirement ID | Preconditions | Test Data | Test Steps | Expected Result | Actual Result | Evidence | Status | File/dòng liên quan |
|---|---|---|---|---|---|---|---|---|---|
| TC-CC-01 | RQ-CC-01 | ENV-IT | 1 ghế, 2 user khác nhau, 10 vòng | Bắn 2 lệnh giữ cùng lúc; kiểm DB và Redis | Đúng 1 thắng; còn lại `SEAT_UNAVAILABLE`; bất biến đúng | 10/10 vòng đúng 1 thắng, 0 lỗi hệ thống | `evidence/CoreFeaturesAuditIT-full.log` dòng `AUDIT\|A\|N=2` | PASS | — |
| TC-CC-02 | RQ-CC-01 | ENV-IT | N=10, 10 vòng | như trên | như trên | 100 request: 10 thắng / 90 từ chối, 0 bán trùng | `AUDIT\|A\|N=10` | PASS | — |
| TC-CC-03 | RQ-CC-01 | ENV-IT | N=50, 10 vòng | như trên | như trên | 500 request, 0 bán trùng | `AUDIT\|A\|N=50` | PASS | — |
| TC-CC-04 | RQ-CC-01 | ENV-IT | N=100, 10 vòng | như trên | như trên | 1000 request, 0 bán trùng | `AUDIT\|A\|N=100` | PASS | — |
| TC-CC-05 | RQ-CC-01 | ENV-IT | N=200, 10 vòng | như trên | như trên | 2000 request, 0 bán trùng | `AUDIT\|A\|N=200` | PASS | — |
| TC-CC-01L…05L | RQ-CC-01 | ENV-LIVE | N=2/10/50/100/200 gửi thẳng inventory (5 vòng mỗi mức); N=2/10 qua gateway (3 vòng) | Bắn N lệnh giữ 1 ghế; kiểm DB và Redis; nhả | Đúng 1 thắng; bất biến đúng; 0 lỗi 5xx | Mọi vòng đúng 1 thắng; 0 bán trùng; 0 vòng sai bất biến; 0 lỗi 5xx; 0 timeout | `evidence/live-core.json` → `A_contention` | PASS | — |
| TC-CC-06 | RQ-CC-01 | ENV-IT, ENV-LIVE | IT: 200 user × 200 ghế khác nhau. Live: 80 request (4 user × 20 ghế) × 3 vòng | Bắn cùng lúc | 100% thành công; không ai bị chặn oan | IT 200/200; live 80/80 cả 3 vòng | `AUDIT\|B`; `live-core.json` → `B_distinct` | PASS | — |
| TC-CC-07 | RQ-CC-01 | ENV-IT | 101 ghế; 100 user xin cặp (i, i+1) chồng lấn; 10 vòng | Bắn cùng lúc | Mỗi ghế tối đa 1 chủ; không hold nào chỉ giữ được một nửa | 10 vòng: không ghế trùng, 0 hold nửa vời (ví dụ vòng 0: 45–47 hold, 90–94 ghế) | `AUDIT\|B2` | PASS | — |
| TC-CC-08 | RQ-CC-01, RQ-CC-02 | ENV-LIVE; IT có sẵn `mot_nguoi_hai_muoi_tab…` | 1 user, 30 request song song (30 ghế khác nhau), trần 20 | Bắn cùng lúc | Đúng 20 thành công, 10 `CUSTOMER_LIMIT_EXCEEDED` | 20 × 201, 10 × 409 `CUSTOMER_LIMIT_EXCEEDED` | `live-core.json` → `C_sameUserMany` | PASS | `PlaceHoldHandler.java:148-159` |
| TC-CC-09 | RQ-CC-01 | ENV-LIVE | 1 user, 10 request **cùng** `Idempotency-Key` | Bắn cùng lúc | Chỉ 1 hold được tạo | 1 × 201, 9 × 409 `REQUEST_IN_PROGRESS`; DB có 1 hold | `live-core.json` → `D_idempotency` | PASS | starter-idempotency |
| TC-CC-10 | RQ-CC-01 | ENV-IT, ENV-LIVE | User A giữ ghế giữa; user B xin cả 3 (IT: 5) ghế | B gửi lệnh giữ | B bị từ chối toàn bộ; báo đúng ghế bận; các ghế khác vẫn AVAILABLE; không có khoá Redis rác | 409 `SEAT_UNAVAILABLE`, `meta.unavailableSeatIds` đúng ghế bận; 0 khoá rác | `AUDIT\|MULTI`; `E_multiSeatOneTaken` | PASS | `RedisAvailabilityGate.java:30-46` |
| TC-CC-11 | RQ-CC-02 | ENV-IT, ENV-LIVE | Khu ngồi 5 chỗ. IT: 20 user × 2 vé, 10 vòng. Live: 8 request × 2 vé | Bắn cùng lúc | Đúng 2 thành công (4 ghế), còn 1 chỗ trống; còn lại `ZONE_SOLD_OUT` | IT: 10 vòng đúng. Live: 2 × 201, 6 × 409 `ZONE_SOLD_OUT`, HELD 4 / AVAILABLE 1 | `AUDIT\|ZONE`; `F_zone.seatedZone` | PASS | `PlaceHoldHandler.java:248-263` |
| TC-CC-12 | RQ-CC-02 | ENV-IT, ENV-LIVE | Khu đứng. IT: 30 chỗ × 60 user × 10 vòng, và IT có sẵn 200 chỗ × 500 user. Live: 10 chỗ × 16 request | Bắn cùng lúc | Phát đúng bằng sức chứa | IT: 30/30 mỗi vòng, 200/500. Live: 10 × 201, 6 × 409 `ZONE_SOLD_OUT`, AVAILABLE = 0 | `AUDIT\|ZONE`; `F_zone.standing`; `existing-ITs.log` (`SeatHoldConcurrencyIT`) | PASS | `JdbcSeatRepository.java:87-113` |
| TC-CC-13 | RQ-CC-05 | ENV-LIVE (TTL 60 s); IT `SeatReleaseIT` | Giữ 1 ghế, không làm gì | Chờ quá `expires_at` | Ghế về AVAILABLE; hold EXPIRED; khoá Redis bị xoá; có sự kiện realtime | AVAILABLE sau 9,9 s quá hạn; EXPIRED; khoá đã xoá; sự kiện tới sau 9,6 s | `live-core.json` → `J_ttl` | PASS | `ExpireHoldsJob.java:57-74` |
| TC-CC-14 | RQ-CC-05 | ENV-LIVE; IT `HoldLifecycleIT.bo_hai_lan…` | Chủ hold nhả 2 lần | `DELETE /v1/holds/{id}` × 2 | 204 cả hai lần (idempotent); ghế AVAILABLE | 204, 204; AVAILABLE | `G_ownership` | PASS | `ReleaseHoldHandler.java:9-11` |
| TC-CC-15 | RQ-CC-07 | ENV-IT, ENV-LIVE | User khác gọi nhả hold của tôi | `DELETE` bằng token người khác | 404 (không lộ hold tồn tại); ghế vẫn HELD | 404 `HOLD_NOT_FOUND`; HELD; Redis lưu `holdId:userId` | `AUDIT\|OWNER`; `G_ownership` | PASS | `ReleaseHoldHandler.java:5-8` |
| TC-CC-16 | RQ-CC-01, RQ-CC-05 | ENV-IT | Chủ nhả đúng lúc 50 người giành ghế; 10 vòng | Bắn đồng thời | Tối đa 1 người có ghế; bất biến đúng | 10/10 vòng tối đa 1 người; nhất quán | `AUDIT\|RACE_RELEASE` | PASS | — |
| TC-CC-17 | RQ-CC-01, RQ-CC-05 | ENV-IT | Hold đã quá hạn; `ExpireHoldsJob.runOnce()` chạy cùng lúc với 50 người giành; 10 vòng | Bắn đồng thời | Tối đa 1 người có ghế; bất biến đúng | 10/10 vòng đúng | `AUDIT\|RACE_EXPIRE` | PASS | — |
| TC-CC-18 | RQ-CC-04 | ENV-IT có sẵn | Payment không phản hồi; webhook báo thất bại | `CheckoutSagaIT.payment_hong_thi_nha_cho`, `WebhookEdgeCasesIT.webhook_bao_that_bai` | Saga bù trừ nhả chỗ; intent vẫn PENDING; ghi REJECTED | Đạt | `evidence/existing-ITs.log` | PASS (IT) / NOT VERIFIED (live) | Live không chạy vì payOS không có sandbox |
| TC-CC-19 | RQ-CC-04 | ENV-IT có sẵn | Thanh toán và hết hạn chạy đua | `HoldLifecycleIT.dat_cho_tu_giu_cho_qua_han`, `chot_ban_sau_khi_huy`, `worker_khong_nha_giu_cho_da_thanh_don`; `ReleaseReserveRaceIT`; `WebhookEdgeCasesIT.webhook_toi_sau_khi_het_han`; `OrderLifecycleIT.worker_khong_dong_don_da_thanh_toan` | Không bán ghế đã trả về kho; không nhả ghế RESERVED; webhook muộn trả NOT_PENDING | Đạt | `existing-ITs.log` | PASS (IT) / NOT VERIFIED (live) | — |
| TC-CC-20 | RQ-CC-03 | ENV-IT có sẵn | Webhook hoặc sự kiện `order.paid` gửi 2 lần; mã giao dịch dùng lại | `OrderLifecycleIT.xac_nhan_thanh_toan_idempotent`, `SeatReleaseIT.settle_idempotent`, `IssueOnOrderPaidIT.su_kien_den_hai_lan`, `WebhookEdgeCasesIT.ma_giao_dich_dung_lai_cho_don_khac` | Chỉ 1 `order.paid`; bán 1 lần; không phát thêm vé; giao dịch trùng ⇒ DUPLICATE | Đạt | `existing-ITs.log` | PASS (IT) / NOT VERIFIED (live) | `tickets.order_item_id UNIQUE` |
| TC-CC-21 | RQ-CC-06 | ENV-IT | Redis bị `docker pause` | Gửi lệnh giữ ghế | Fail-closed: `INVENTORY_UNAVAILABLE` trong khoảng 1 s; DB không đổi | `INVENTORY_UNAVAILABLE` sau 1,0–1,3 s; DB không đổi | `AUDIT\|REDIS_DOWN` | PASS | `PlaceHoldHandler.java:209-216` |
| TC-CC-22 | RQ-CC-06 | ENV-IT | Như TC-CC-21; sau đó unpause Redis; chờ 2 s; giữ lại **cùng ghế** | Lặp 10 lần trong 2 lượt chạy, cộng 2 lần trong TC-CC-21 | Ghế giữ lại được, vì DB vẫn AVAILABLE | **Có khoá Redis mồ côi ở 20/22 lần có kiểm tra khoá (TTL ≈ 598 s).** Ghế AVAILABLE trong DB nhưng mọi lệnh giữ đều 409 `SEAT_UNAVAILABLE` cho tới khi khoá hết hạn. | `evidence/CoreFeaturesAuditIT-full.log` (`REDIS_DOWN_SUMMARY orphan_after_2s=10`); `CoreFeaturesAuditIT-redis-repeat.log` (9/10) | **FAIL → BUG-01** | `PlaceHoldHandler.java:209-216`, `RedisAvailabilityGate.java:60-71` |
| TC-CC-23 | RQ-CC-06 | ENV-IT | Ghế HELD; `FLUSHALL` Redis (mô phỏng Redis restart không persist); 50 người giành | Bắn đồng thời | DB vẫn chặn; 0 người thắng; khoá của người thua được dọn | 0 thắng, 50 × `SEAT_UNAVAILABLE`, HELD vẫn 1, 0 khoá rác | `AUDIT\|REDIS_FLUSH` | PASS | `PlaceHoldHandler.java:223-237` |
| TC-CC-24 | RQ-CC-06 | ENV-IT có sẵn | Cổng Redis "mù" (luôn cho qua); 200 người giành 1 ghế; ghi SQL thẳng hai dòng ACTIVE | `OversellBackstopIT` | DB chỉ cho 1; unique index từ chối | Đạt | `existing-ITs.log` | PASS | `V0100__inventory.sql:142` |
| TC-CC-25 | RQ-CC-06 | ENV-LIVE | Backend inventory restart khi có hold | — | Hold còn nguyên trong DB và Redis; worker tiếp tục dọn | Không chạy: restart service đang phục vụ người dùng local có rủi ro, và không có môi trường cô lập riêng cho bước này. Theo thiết kế, handler không giữ trạng thái trong bộ nhớ. | — | NOT VERIFIED | — |
| TC-CC-26 | RQ-CC-07 | Đọc mã | Nhả khoá Redis có kiểm chủ không | Đọc `RedisAvailabilityGate.release` | Xoá có điều kiện theo `holdId` | `DEL` vô điều kiện, không so giá trị `holdId:userId` | `RedisAvailabilityGate.java:75-88` | PARTIAL → BUG-07 (Low) | — |
