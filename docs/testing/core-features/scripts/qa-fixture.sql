-- Dữ liệu test riêng cho đợt audit core-features. CHỈ chạy trên inventory_db local.
-- Hai suất QA: ...0001 (đo tải, realtime) và ...0002 (kiểm tra không nhận nhầm sự kiện suất khác).
BEGIN;
DELETE FROM seat_reservations WHERE event_session_id IN ('a0a0a0a0-0000-4000-8000-000000000001','a0a0a0a0-0000-4000-8000-000000000002');
DELETE FROM seat_hold_items WHERE hold_id IN (SELECT id FROM seat_holds WHERE event_session_id IN ('a0a0a0a0-0000-4000-8000-000000000001','a0a0a0a0-0000-4000-8000-000000000002'));
DELETE FROM seat_holds WHERE event_session_id IN ('a0a0a0a0-0000-4000-8000-000000000001','a0a0a0a0-0000-4000-8000-000000000002');
DELETE FROM session_seats WHERE event_session_id IN ('a0a0a0a0-0000-4000-8000-000000000001','a0a0a0a0-0000-4000-8000-000000000002');
DELETE FROM session_inventory WHERE event_session_id IN ('a0a0a0a0-0000-4000-8000-000000000001','a0a0a0a0-0000-4000-8000-000000000002');

INSERT INTO session_inventory (id, event_session_id, event_id, organization_id, sales_open_at, sales_close_at,
  max_seated_per_hold, max_standing_per_hold, max_units_per_hold, max_tickets_per_customer, hold_ttl_seconds, materialized_at)
SELECT gen_random_uuid(), s::uuid, 'a0a0a0a0-0000-4000-8000-0000000000e1', 'a0a0a0a0-0000-4000-8000-0000000000f1',
       now() - interval '1 day', now() + interval '30 days', 8, 8, 10, 20, 60, now()
FROM unnest(ARRAY['a0a0a0a0-0000-4000-8000-000000000001','a0a0a0a0-0000-4000-8000-000000000002']) s;

-- QA-SEAT: 6 hàng x 20 ghế đích danh
INSERT INTO session_seats (id, event_session_id, seat_code, zone_code, admission_type, section_label, row_label, seat_label, pos_x, pos_y, ticket_type_id, ticket_type_name, price_vnd)
SELECT gen_random_uuid(), s::uuid, 'QA-SEAT-' || r || '-' || c, 'QA-SEAT', 'SEATED', 'QA', r::text, c::text, c, r,
       'a0a0a0a0-0000-4000-8000-0000000000a1', 'QA ghế', 100000
FROM unnest(ARRAY['a0a0a0a0-0000-4000-8000-000000000001','a0a0a0a0-0000-4000-8000-000000000002']) s,
     generate_series(1,6) r, generate_series(1,20) c;
-- QA-ZONE: khu ngồi 5 chỗ, bán theo số lượng
INSERT INTO session_seats (id, event_session_id, seat_code, zone_code, admission_type, section_label, row_label, seat_label, pos_x, pos_y, ticket_type_id, ticket_type_name, price_vnd)
SELECT gen_random_uuid(), 'a0a0a0a0-0000-4000-8000-000000000001', 'QA-ZONE-1-' || c, 'QA-ZONE', 'SEATED', 'QA', '1', c::text, c, 1,
       'a0a0a0a0-0000-4000-8000-0000000000a2', 'QA khu', 80000
FROM generate_series(1,5) c;
-- QA-GA: vé đứng 10 chỗ
INSERT INTO session_seats (id, event_session_id, seat_code, zone_code, admission_type, ticket_type_id, ticket_type_name, price_vnd)
SELECT gen_random_uuid(), 'a0a0a0a0-0000-4000-8000-000000000001', 'QA-GA-' || lpad(c::text, 4, '0'), 'QA-GA', 'STANDING',
       'a0a0a0a0-0000-4000-8000-0000000000a3', 'QA đứng', 50000
FROM generate_series(1,10) c;
COMMIT;
SELECT event_session_id, zone_code, admission_type, count(*) FROM session_seats
 WHERE event_session_id::text LIKE 'a0a0a0a0-%' GROUP BY 1,2,3 ORDER BY 1,2;
