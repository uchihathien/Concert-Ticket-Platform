# 03 — Kết quả kiểm thử chống bán trùng ghế

## 1. Tổng hợp

| Nhóm | Số TC | PASS | FAIL | PARTIAL | NOT VERIFIED |
|---|---|---|---|---|---|
| Tranh chấp 1 ghế (IT + live) | 6 | 6 | 0 | 0 | 0 |
| Nhiều ghế, chồng lấn, idempotency, giới hạn mỗi khách | 5 | 5 | 0 | 0 | 0 |
| Sức chứa khu / vé đứng | 2 | 2 | 0 | 0 | 0 |
| Hết hạn, nhả, quyền sở hữu, chạy đua | 5 | 5 | 0 | 0 | 0 |
| Thanh toán (thất bại, chạy đua với hết hạn, callback trùng) | 3 | 3 (IT) | 0 | 0 | 3 (live) |
| Hạ tầng (Redis treo, Redis mất dữ liệu, gate mù, restart) | 5 | 3 | **1** | 0 | 1 |
| Quyền sở hữu khoá Redis (đọc mã) | 1 | 0 | 0 | 1 | 0 |

Ghi chú: 6 TC tranh chấp gồm TC-CC-01…05 và nhóm live TC-CC-01L…05L tính là 1.

## 2. Bằng chứng gốc

| File | Nội dung |
|---|---|
| `evidence/CoreFeaturesAuditIT-full.log` | Lần chạy cuối: 11/11 test xanh, kèm các dòng `AUDIT\|…` |
| `evidence/CoreFeaturesAuditIT.log` | Lần chạy đầu: 10 test, 1 lỗi (phát hiện BUG-01) |
| `evidence/CoreFeaturesAuditIT-redis.log` | Chạy riêng TC-CC-21 với chờ 500 ms: không có khoá mồ côi (0/1) |
| `evidence/CoreFeaturesAuditIT-redis-repeat.log` | Lặp 10 lần: 9/10 có khoá mồ côi |
| `evidence/existing-ITs.log` | 14 lớp IT sẵn có (inventory, ordering, payment, ticketing): **106 test, 0 lỗi** |
| `evidence/live-core.json`, `evidence/live-core.stderr.log` | Kiểm thử trên hệ thống local đang chạy |

## 3. Tranh chấp 1 ghế: ENV-IT, 10 vòng mỗi mức, dữ liệu mới mỗi vòng

| N đồng thời | Tổng request | Thắng / vòng | Bán trùng | Lỗi hệ thống | avg (ms) | p95 | p99 | max |
|---|---|---|---|---|---|---|---|---|
| 2 | 20 | 1 | 0 | 0 | 2 | 4 | 5 | 5 |
| 10 | 100 | 1 | 0 | 0 | 3 | 5 | 6 | 7 |
| 50 | 500 | 1 | 0 | 0 | 10 | 20 | 32 | 33 |
| 100 | 1000 | 1 | 0 | 0 | 18 | 33 | 35 | 38 |
| 200 | 2000 | 1 | 0 | 0 | 33 | 66 | 87 | 94 |

- Sau mỗi vòng: DB có đúng 1 ghế HELD và 1 dòng hold item ACTIVE.
- Khoá Redis mang `holdId` của đúng người thắng.
- Tổng cộng 3620 request tranh chấp, **0 bán trùng**.

## 4. Tranh chấp 1 ghế: ENV-LIVE (hệ thống local)

| Đích | N | Vòng | Tổng | 201 | Từ chối đúng nghiệp vụ | Lỗi hệ thống | Timeout | Bán trùng | Sai bất biến |
|---|---|---|---|---|---|---|---|---|---|
| inventory | 2 | 5 | 10 | 5 | 5 × 409 SEAT_UNAVAILABLE | 0 | 0 | 0 | 0 |
| inventory | 10 | 5 | 50 | 5 | 45 × 409 | 0 | 0 | 0 | 0 |
| inventory | 50 | 5 | 250 | 5 | 245 × 409 | 0 | 0 | 0 | 0 |
| inventory | 100 | 5 | 500 | 5 | 495 × 409 | 0 | 0 | 0 | 0 |
| inventory | 200 | 5 | 1000 | 5 | 995 × 409 | 0 | 0 | 0 | 0 |
| gateway | 2 | 3 | 6 | 3 | 3 × 409 | 0 | 0 | 0 | 0 |
| gateway | 10 | 3 | 30 | 3 | 23 × 409 + 4 × 429 (rate limit) | 0 | 0 | 0 | 0 |

- Bất biến DB và Redis được kiểm ở **mọi** vòng:
  - HELD = số người giữ = số hold item ACTIVE;
  - 0 ghế nằm trong 2 hold;
  - số khoá Redis = số ghế đích danh đang HELD;
  - khoá Redis thuộc đúng người thắng.
- Trạng thái đầu và cuối của 2 suất QA đều sạch: 0 HELD, 0 khoá Redis.

## 5. Các kịch bản khác

| Kịch bản | ENV-IT | ENV-LIVE |
|---|---|---|
| Nhiều người, ghế khác nhau | 200/200 thành công, 254–281 ms tổng | 3 vòng × 80/80 thành công |
| Cặp ghế chồng lấn (all-or-nothing) | 10 vòng, 0 ghế trùng, 0 giữ nửa vời | — |
| 1 người, 30 request song song (trần 20) | (IT có sẵn: 20 tab, trần 10 ⇒ 10) | 20 × 201 + 10 × `CUSTOMER_LIMIT_EXCEEDED` |
| Cùng `Idempotency-Key` × 10 song song | — | 1 × 201 + 9 × `REQUEST_IN_PROGRESS`; 1 hold trong DB |
| Xin nhiều ghế khi 1 ghế đã bị giữ | 409, báo đúng ghế, 0 khoá rác | 409, `meta.unavailableSeatIds` đúng, 0 khoá rác |
| Khu ngồi 5 chỗ, mỗi request xin 2 | 10 vòng: 2 thắng, 4 HELD, 1 trống | 2 × 201, 6 × `ZONE_SOLD_OUT`, HELD 4 / AVAILABLE 1 |
| Khu đứng | 10 vòng × (30 chỗ / 60 người): 30 thắng | 10 chỗ / 16 request: 10 thắng, AVAILABLE 0 |
| Người khác nhả hold của tôi | `HOLD_NOT_FOUND` | 404; ghế vẫn HELD |
| Chủ nhả 2 lần | (IT có sẵn) | 204, 204 |
| Nhả đúng lúc 50 người giành | 10 vòng, tối đa 1 người có ghế, nhất quán | — |
| Worker hết hạn đúng lúc 50 người giành | 10 vòng, tối đa 1 người có ghế, nhất quán | — |
| TTL 60 s | (IT có sẵn `SeatReleaseIT`) | Ghế AVAILABLE sau 9,9 s quá hạn; hold EXPIRED; khoá Redis đã xoá; sự kiện realtime sau 9,6 s |
| Redis treo | `INVENTORY_UNAVAILABLE` sau khoảng 1 s; DB không đổi ✔ | — |
| **Redis hồi phục** | **Khoá mồ côi 20/22 lần ⇒ ghế AVAILABLE nhưng không giữ được khoảng 10 phút ✘** | — |
| Redis mất dữ liệu (`FLUSHALL`) khi ghế HELD | 50 người giành: 0 thắng; DB chặn | — |

## 6. Thanh toán và phát vé (IT sẵn có, PASS)

| Kịch bản | Test |
|---|---|
| Thanh toán thất bại hoặc payment không phản hồi ⇒ nhả chỗ | `CheckoutSagaIT.payment_hong_thi_nha_cho`, `bu_tru_hong_thi_job_quet_don_not`; `WebhookEdgeCasesIT.webhook_bao_that_bai` |
| Bấm thanh toán 2 lần cùng một hold ⇒ 1 đơn | `CheckoutSagaIT.bam_hai_lan_chi_mot_don`; `OrderIdempotencyIT` (6 test) |
| Thanh toán và hết hạn chạy đua | `HoldLifecycleIT` (7 test); `ReleaseReserveRaceIT`; `WebhookEdgeCasesIT.webhook_toi_sau_khi_het_han`; `OrderLifecycleIT.worker_khong_dong_don_da_thanh_toan` |
| Callback trùng | `OrderLifecycleIT.xac_nhan_thanh_toan_idempotent` (1 `order.paid`); `SeatReleaseIT.settle_idempotent` (bán 1 lần); `IssueOnOrderPaidIT.su_kien_den_hai_lan` (không phát thêm vé); `WebhookEdgeCasesIT.ma_giao_dich_dung_lai_cho_don_khac` (DUPLICATE) |
| Luồng payOS đầy đủ, chữ ký webhook | `PayosPaymentFlowIT` (22 test) |

**Không chạy trên hệ thống thật**, vì payOS không có sandbox. Mỗi đơn sẽ mở một link thanh toán thật (`load-tests/README.md`). Các mục này được đánh dấu NOT VERIFIED (live).

## 7. Có race condition không?

| Loại | Kết quả |
|---|---|
| Race dẫn tới **bán trùng hoặc bán vượt** | **Không phát hiện**, qua hơn 7000 request tranh chấp (IT và live), 10 vòng lặp mỗi kịch bản IT, và các kịch bản nhả hoặc hết hạn chạy đua. |
| Race dẫn tới **mất khả dụng** | **Có (BUG-01).** Lệnh Lua tới Redis đúng lúc Redis treo vẫn được thực thi sau khi client đã timeout và rollback. Kết quả là khoá Redis mồ côi chặn ghế tới hết TTL, trong khi DB vẫn AVAILABLE. Đây không phải bán trùng, nhưng làm mất doanh thu và gây hiển thị sai ("còn trống" mà bấm thì báo đã có người). |
