-- Cửa "còn nhận người mua mới hay không" của một suất, do Catalog điều khiển bằng hai loại message:
--   session.sales_halted  -> halted_at    (sự kiện bị rút xuống hoặc bị huỷ)
--   session.published     -> published_at (sự kiện được bán, hoặc bán lại)
--
-- Suất ĐANG DỪNG khi và chỉ khi halted_at không cũ hơn published_at. Cả hai mốc đều theo đồng hồ
-- của Catalog và chỉ mốc mới nhất của mỗi loại được giữ, nên kết quả không phụ thuộc thứ tự hai
-- message tới nơi — chúng đi hai queue khác nhau, và "rút xuống rồi bán lại ngay" tới ngược thứ
-- tự là chuyện có thật.
--
-- BẢNG RIÊNG chứ không phải hai cột trên session_inventory, vì lệnh dừng có thể tới TRƯỚC khi suất
-- được dựng: message publish mang hàng nghìn ghế, message dừng thì bé xíu. Hai cột trên một hàng
-- chưa tồn tại là một UPDATE khớp 0 dòng — tức là mất lệnh dừng mà không có lỗi nào. Cũng vì thế
-- mà KHÔNG có khoá ngoại sang session_inventory.
--
-- Không đụng sales_close_at: đó là giờ đóng bán ban tổ chức đã LÊN LỊCH. Ghi đè nó bằng mốc dừng
-- thì lần publish lại không còn biết giờ đóng bán thật là bao giờ.
CREATE TABLE session_sales_gate (
    event_session_id UUID        PRIMARY KEY,
    halted_at        TIMESTAMPTZ,
    -- UNPUBLISHED | CANCELLED. Để người vận hành đọc; không tham gia quyết định đóng/mở.
    halt_reason      TEXT,
    published_at     TIMESTAMPTZ,
    updated_at       TIMESTAMPTZ NOT NULL DEFAULT now()
);
