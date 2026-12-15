-- Đồng bộ sơ đồ chỗ theo phần thay đổi: GET /v1/sessions/{id}/seats/changes?since=V trả đúng những
-- chỗ đã đổi sau version V, bằng một câu truy vấn theo index — không đọc lại cả nghìn chỗ mỗi lần.
--
-- status_version = availability_version của suất tại lần cuối chỗ này đổi trạng thái (hoặc giá, toạ độ).
--   * Mọi UPDATE đổi trạng thái đặt nó về NULL ("đã đổi, chưa có version").
--   * bumpAvailabilityVersion — bước CUỐI của mọi giao dịch đổi tồn kho — lấy version mới rồi gán cho
--     các chỗ NULL của suất ngay trong cùng câu lệnh.
-- UPDATE vào hàng session_inventory giữ khoá tới COMMIT, nên version tăng đúng theo thứ tự commit: người
-- đọc thấy version V thì mọi giao dịch có version <= V đã commit, giao dịch nào commit sau sẽ mang
-- version > V. Vì vậy "status_version > V" không bao giờ bỏ sót thay đổi.
--
-- NULL đã commit vẫn có thể tồn tại: reserve (HELD -> RESERVED) và settle (RESERVED -> SOLD) cố ý không
-- tăng version. Truy vấn phần thay đổi luôn gồm cả "status_version IS NULL" nên không mất chúng; lần tăng
-- version kế tiếp của suất sẽ gán số cho chúng.
--
-- 0 cho dữ liệu có sẵn: client nào cũng tải bản đầy đủ trước, nên không cần biết lịch sử cũ.
ALTER TABLE session_seats ADD COLUMN status_version BIGINT DEFAULT 0;

-- Một index cho cả hai nhánh của truy vấn phần thay đổi: khoảng "> V" và "IS NULL" (btree có lưu NULL).
CREATE INDEX idx_seat_status_version ON session_seats (event_session_id, status_version);
