-- inventory-service: nhả ghế khi đơn được hoàn tiền.
--
-- Một đặt chỗ đã SETTLED (ghế SOLD) mà đơn bị hoàn thì ghế phải về AVAILABLE để bán lại. Trạng thái đích là
-- REFUNDED chứ không phải CANCELLED, vì ba trạng thái kết thúc còn lại đều nghĩa là "chưa từng bán":
--   CANCELLED : Ordering chủ động nhả khi đơn chưa trả tiền
--   EXPIRED   : hạn đặt chỗ tự dọn, không ai yêu cầu (dấu hiệu lưới phía trên hỏng)
--   REFUNDED  : ĐÃ bán rồi hoàn — khác hẳn về mặt vận hành và báo cáo
-- REFUNDED cũng là dấu để reclaim (giành lại ghế cho tiền treo) không "hồi sinh" một đặt chỗ đã được hoàn.
ALTER TABLE seat_reservations DROP CONSTRAINT ck_reservation_status;
ALTER TABLE seat_reservations
    ADD CONSTRAINT ck_reservation_status CHECK (status IN ('RESERVED', 'SETTLED', 'CANCELLED', 'EXPIRED', 'REFUNDED'));
