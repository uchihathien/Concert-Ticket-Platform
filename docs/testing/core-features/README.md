# Kiểm thử chuyên sâu: chống bán trùng ghế và sơ đồ ghế realtime (2026-12-15)

## Báo cáo

Đọc theo thứ tự 01 → 09. Bắt đầu nhanh với [09_FINAL_CONCLUSION.md](09_FINAL_CONCLUSION.md) và [07_BUG_REPORT.md](07_BUG_REPORT.md).

## `scripts/`

Không nằm trong mã nguồn chức năng.

| File | Mục đích |
|---|---|
| `CoreFeaturesAuditIT.java` | IT audit, chạy trong bản sao backend tại `services/inventory-service/src/test/java/com/nexaticket/inventory/`. Lệnh: `../../mvnw verify -Dit.test=CoreFeaturesAuditIT -Dtest=none -Dsurefire.failIfNoSpecifiedTests=false` |
| `qa-fixture.sql` | Dữ liệu test riêng cho `inventory_db` local |
| `live-core.mjs` | Tranh chấp, nhiều ghế, idempotency, khu, quyền sở hữu, realtime, TTL trên hệ thống local |
| `realtime-latency.mjs` | Đo độ trễ WebSocket, gộp sự kiện, cô lập theo suất |
| `sdk-client-realtime.mjs` | Chạy mã client realtime thật của web và mobile với 2 client |
| `seatmap-e2e.mjs` | Tạo sơ đồ động qua API quản trị → publish → so khớp → khoá sửa |
| `web-realtime-e2e.mjs` | E2E realtime trên giao diện web thật (localhost:3000): PASS, giao diện đổi sau 112–297 ms (đã chạy lại sau khi sửa ENV-01) |
| `bug11-booking-bar.mjs` | Đo thanh mua và ô mã khuyến mãi ở 375 / 390 / 768 / 1440 px, dùng để kiểm tra lại BUG-11 sau khi sửa |

## `evidence/`

Log Maven, JSON kết quả và ảnh chụp (`shots/`).

## Lưu ý an toàn

Mọi script chỉ trỏ tới `localhost`:

- không dùng tài khoản thật;
- không gọi payOS;
- tự nhả mọi giữ chỗ đã tạo.
