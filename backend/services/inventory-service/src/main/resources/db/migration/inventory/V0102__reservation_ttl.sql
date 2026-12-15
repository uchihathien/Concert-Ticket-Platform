-- Hạn cho đặt chỗ (G2).
--
-- seat_reservations.status = 'RESERVED' trước đây KHÔNG có hạn nào. Nó chỉ rời trạng thái đó khi
-- Ordering gọi SETTLE (đã thanh toán) hoặc CANCEL (đơn đóng / saga bù trừ). Nếu Ordering chết giữa
-- "ghế đã RESERVED" và "đơn đã được ghi", không có đơn nào để hết hạn và không có saga nào còn
-- nhớ — ghế nằm ở RESERVED vĩnh viễn, và hạn mức mua của khách (holder_user_id) cũng kẹt theo.
--
-- Hạn này là lưới cuối cùng, đứng SAU các lưới của Ordering (sagas.md §2): bù trừ đồng bộ, job quét
-- saga, hết hạn đơn 15 phút. Vì vậy mặc định 30 phút — gấp đôi cửa sổ thanh toán — để nó không bao
-- giờ nhả ghế của một đơn mà Ordering còn coi là có thể trả tiền.
--
-- Dòng đã có: mặc định được tính MỘT lần lúc ALTER (now() là STABLE, Postgres không viết lại bảng),
-- nên đặt chỗ cũ còn RESERVED sẽ hết hạn sau 30 phút kể từ lúc triển khai — đủ cho đơn đang chờ
-- thanh toán (<= 15 phút) và dọn nốt những dòng mồ côi.
ALTER TABLE seat_reservations
    ADD COLUMN expires_at TIMESTAMPTZ NOT NULL DEFAULT (now() + interval '30 minutes');

-- EXPIRED khác CANCELLED có chủ đích: CANCELLED là Ordering chủ động nhả, EXPIRED là hạn này tự dọn
-- mà không ai yêu cầu — một dòng EXPIRED là dấu hiệu có lưới phía trên bị hỏng, đáng để điều tra.
ALTER TABLE seat_reservations DROP CONSTRAINT ck_reservation_status;
ALTER TABLE seat_reservations
    ADD CONSTRAINT ck_reservation_status CHECK (status IN ('RESERVED', 'SETTLED', 'CANCELLED', 'EXPIRED'));

-- Job quét hạn chỉ cần đúng tập còn RESERVED — nhỏ, vì phần lớn đặt chỗ rời trạng thái này trong
-- vòng 15 phút.
CREATE INDEX idx_reservation_expiry ON seat_reservations (expires_at)
    WHERE status = 'RESERVED';
