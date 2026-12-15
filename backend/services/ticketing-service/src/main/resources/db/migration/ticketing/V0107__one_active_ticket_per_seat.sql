-- ---------------------------------------------------------------------------
-- Một ghế chỉ có thể mang MỘT vé còn hiệu lực.
--
-- Lớp bảo vệ cuối cùng, đứng sau tất cả những gì ordering và inventory đã làm. order_item_id UNIQUE
-- (V0100) chỉ chặn việc phát đôi cho CÙNG MỘT dòng đơn; nó không thấy được trường hợp hai dòng đơn
-- KHÁC NHAU cùng trỏ vào một ghế — thứ xảy ra khi một đơn bị đóng, ghế được nhả và bán cho người
-- khác, rồi order.paid của đơn cũ vẫn tới được ticketing. Hai người cầm hai mã QR hợp lệ cho cùng
-- một chỗ là hậu quả, và nó chỉ lộ ra ở cửa soát vé.
--
-- Vì sao điều kiện là `status <> 'REVOKED'` chứ không phải `status = 'VALID'`
--   Một vé đã CHECKED_IN vẫn đang chiếm chỗ (khách đang ở trong, hoặc đã ra ngoài và còn được vào
--   lại). Chỉ thu hồi mới nhả ghế — và khi đó ghế bán lại được, nên index bán phần này không cản.
--
-- Vì sao chỉ khoá theo session_seat_id
--   Đó là id của một dòng trong bảng chỗ của inventory và đã gắn với đúng một suất. Vé đứng
--   (STANDING) cũng mỗi vé một dòng riêng (seat_code dạng ZONE-0001), nên cùng một khoá áp dụng cho
--   cả hai loại, không cần tách.
--
-- Nếu migration này dừng ở bước kiểm tra: đã có dữ liệu trùng sẵn từ trước. Không tự sửa được — chỉ
-- người mới biết nên thu hồi vé nào trong hai vé — nên dừng và liệt kê, thay vì chọn bừa.
-- ---------------------------------------------------------------------------
DO $$
DECLARE
    dup RECORD;
    report TEXT := '';
BEGIN
    FOR dup IN
        SELECT session_seat_id, count(*) AS n, string_agg(id::text, ', ' ORDER BY issued_at) AS ticket_ids
          FROM tickets
         WHERE status <> 'REVOKED'
         GROUP BY session_seat_id
        HAVING count(*) > 1
         LIMIT 20
    LOOP
        report := report || format(E'\n  ghế %s có %s vé hiệu lực: %s', dup.session_seat_id, dup.n, dup.ticket_ids);
    END LOOP;

    IF report <> '' THEN
        RAISE EXCEPTION 'Không thể tạo uq_ticket_active_seat: đã có ghế mang nhiều vé hiệu lực. Thu hồi bớt vé rồi chạy lại.%', report;
    END IF;
END
$$;

CREATE UNIQUE INDEX uq_ticket_active_seat
    ON tickets (session_seat_id)
 WHERE status <> 'REVOKED';
