-- Mã khuyến mãi mà đơn đã dùng, theo id chứ không chỉ theo chữ.
--
-- promotion_code đã có từ V0100 nhưng chỉ là chữ: ban tổ chức xoá mã GIAM50 rồi tạo lại một mã
-- GIAM50 khác thì hai mã ấy dùng chung bộ đếm nếu đếm theo chữ. Đếm theo id thì không.
--
-- Không có khoá ngoại: bảng promotions nằm ở catalog_db.
ALTER TABLE orders ADD COLUMN promotion_id UUID;

-- Đếm lượt dùng lúc ghi đơn: theo mã, và theo mã + khách.
CREATE INDEX ix_orders_promotion ON orders (promotion_id, user_id) WHERE promotion_id IS NOT NULL;
