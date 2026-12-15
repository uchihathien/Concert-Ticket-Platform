-- Job quét tìm saga kẹt ở STARTED quá hạn (G2).
--
-- Saga STARTED nghĩa là "process đang chạy bước nào đó, hoặc đã chết giữa chừng". Phân biệt hai
-- trường hợp chỉ bằng thời gian: updated_at được đẩy lên ở MỖI bước (đặt chỗ, mở intent...), nên
-- một saga còn sống không bao giờ nằm yên lâu. Chỉ mục riêng cho đúng tập này — nhỏ, vì phần lớn
-- saga rời STARTED trong vài giây — để job quét mỗi 30 giây không phải duyệt cả bảng.
CREATE INDEX idx_saga_started ON checkout_sagas (updated_at)
    WHERE status = 'STARTED';
