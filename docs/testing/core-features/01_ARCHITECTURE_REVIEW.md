# 01 — Rà soát kiến trúc: chống bán trùng ghế và sơ đồ ghế realtime

- **Ngày:** 2026-12-15
- **Phạm vi mã nguồn:**
  - Backend `worktrees/backend-main/backend` (nhánh `fix/tro-ly-ai`)
  - Frontend `worktrees/frontend-main` (nhánh `fix/tro-ly-ai`)
  - Triển khai: `Concert-Ticket-Platform/deploy`
- **Viết tắt đường dẫn:**
  - `INV` = `backend/services/inventory-service/src/main/java/com/nexaticket/inventory`
  - `RT` = `backend/services/realtime-gateway/src/main/java/com/nexaticket/realtime`
  - `SDK` = `frontend packages/ts-sdk/src`

## 1. Thành phần tham gia

| Tầng | Thành phần | Vai trò trong 2 yêu cầu trọng tâm |
|---|---|---|
| Web | `apps/web-customer` (Next.js), `SeatPicker.tsx`, `@nexaticket/ui SeatMapCanvas` | Vẽ sơ đồ, chọn khu + số lượng, gọi giữ chỗ |
| Mobile | `apps/mobile` (Expo), `app/(customer)/booking/[sessionId].tsx`, `components/booking/FloorPlanPreview.tsx` | Như web, vẽ bằng react-native-svg |
| Admin | `apps/web-admin/src/components/FloorPlanEditor.tsx`; `apps/web-platform` (khung mẫu của nền tảng) | Tạo và sửa mặt bằng: sân khấu, các khu GRID/ARC/TABLE, vé đứng |
| Gateway | `api-gateway` | Định tuyến `/v1/**`, rate limit giữ chỗ 5 rps/người (burst 10) |
| Catalog | `catalog-service` | Lưu mặt bằng (`venues`, `venue_zones`, `concert_templates*`) và sinh toạ độ ghế (`FloorPlan.java`). Phát `SessionPublished` kèm danh sách ghế. |
| Inventory | `inventory-service` | **Nguồn sự thật về trạng thái ghế**: giữ chỗ, nhả, đặt chỗ, chốt bán |
| Realtime | `realtime-gateway` | Nhận `AvailabilityChanged` từ RabbitMQ, đẩy xuống WebSocket `/ws/sessions/{id}` |
| Ordering / Payment / Ticketing | | Đơn hàng, webhook payOS, phát vé QR |
| Dữ liệu | PostgreSQL `inventory_db`; Redis (cổng giữ chỗ); RabbitMQ exchange `nexaticket.availability` | |

## 2. API thực tế (đọc từ controller)

| Mục đích | Method / Path | File |
|---|---|---|
| Lấy sơ đồ ghế, trạng thái từng ghế | `GET /v1/sessions/{eventSessionId}/seats`. ETag yếu `W/"version-viewer"`, có 304. | `INV/interfaces/rest/SeatMapController.java:42-60` |
| Lấy mặt bằng (sân khấu, đường bao khu) | `GET /v1/events/{slug}/floor-plan`, cache 10 phút | `catalog/interfaces/rest/PublicCatalogController.java:147` |
| Giữ chỗ | `POST /v1/sessions/{eventSessionId}/holds`. Body `{seatIds?, seatedZones?, standing?}`; bắt buộc header `Idempotency-Key`. | `INV/interfaces/rest/HoldController.java:80-91` |
| Nhả giữ chỗ | `DELETE /v1/holds/{holdId}` | `HoldController.java:93-96` |
| Đặt chỗ (chuyển hold thành đơn) | Internal: `InternalReservationController` → `ReserveSeatsHandler` | `INV/interfaces/rest/InternalReservationController.java` |
| Tạo đơn | `POST /v1/orders` (`holdId`, `promotionCode`) | ordering-service |
| Thanh toán | Webhook payOS → `HandlePayosWebhookHandler` → `ConfirmTransferHandler` | payment-service |
| Chốt bán / huỷ | AMQP `OrderPaidListener` → `SettleReservationHandler`; `OrderClosedListener` | `INV/infrastructure/amqp/*` |
| Realtime | `ws://<host>:8100/ws/sessions/{eventSessionId}`. Message `{"type":"availability","eventSessionId","version"}` | `RT/interfaces/ws/WebSocketConfig.java:41`, `SeatMapWebSocketHandler.java` |
| Sửa mặt bằng | `PUT /v1/organizations/{org}/venues/{venueId}/zones` | `catalog/interfaces/rest/OrganizationSeatingController.java:143` |

## 3. Cơ chế kiểm soát đồng thời

### 3.1 Luồng giữ chỗ

`PlaceHoldHandler.handle()` (`INV/application/command/PlaceHoldHandler.java:124-187`) chạy trong một giao dịch `@Transactional`:

```
Client ──POST /holds (Idempotency-Key)──► api-gateway (rate limit 5 rps/user)
   │
   ▼  starter-idempotency filter: cùng key đang chạy ⇒ 409 REQUEST_IN_PROGRESS; đã xong ⇒ trả lại kết quả cũ
PlaceHoldHandler.handle  ── @Transactional ─────────────────────────────────────────────
 1. Đọc session_inventory; kiểm khung giờ bán, trần mỗi lần giữ          (dòng 129-144)
 2. pg_advisory_xact_lock(hash(user:session))                            (dòng 148; JdbcSeatRepository.java:28-35)
    → tuần tự hoá các request của CÙNG một người trên CÙNG một suất
 3. Kiểm trần cộng dồn mỗi khách (max_tickets_per_customer)              (dòng 150-159)
 4a. Ghế đích danh: Redis Lua "kiểm hết rồi mới SET", key hold:{session}:seat,
     value holdId:userId, EX = hold_ttl_seconds                          (dòng 206-216; RedisAvailabilityGate.java:30-72)
     - Redis lỗi ⇒ INVENTORY_UNAVAILABLE (fail-closed, ADR-0004)
     - đăng ký afterCompletion: rollback ⇒ xoá key                       (dòng 223, 280-289)
     - SELECT … ORDER BY id FOR UPDATE; UPDATE … WHERE status='AVAILABLE' (JdbcSeatRepository.java:54-80)
     - số dòng cập nhật ≠ số ghế xin ⇒ SEAT_UNAVAILABLE (DB thắng Redis)  (dòng 228-237)
 4b. Vé theo khu: SELECT … FOR UPDATE SKIP LOCKED, sắp theo vị trí gần sân khấu (JdbcSeatRepository.java:116-146)
 4c. Vé đứng: SELECT … FOR UPDATE SKIP LOCKED                            (JdbcSeatRepository.java:87-113)
     - không đủ ⇒ ZONE_SOLD_OUT, rollback toàn bộ (all-or-nothing)
 5. INSERT seat_holds + seat_hold_items(ACTIVE)
    → unique index một phần uq_hold_item_active là chốt chặn cuối       (V0100__inventory.sql:142)
 6. UPDATE session_inventory.availability_version (giữ khoá dòng tới commit)
 7. afterCommit → RabbitMQ nexaticket.availability {sessionId, version}
────────────────────────────────────────────────────────────────────────────────────────
realtime-gateway: AvailabilityListener → UpdateCoalescer (gộp mỗi 200 ms) → WebSocket tới mọi subscriber của suất
Client: nhận version → GET /seats với If-None-Match → vẽ lại
```

### 3.2 Các lớp bảo vệ

| Lớp | Cơ chế | Vị trí |
|---|---|---|
| Idempotency | Header `Idempotency-Key` bắt buộc. Trùng key khi đang chạy ⇒ 409 `REQUEST_IN_PROGRESS`. | `starter-idempotency` |
| Rate limit | 5 rps/người, burst 10, cho `POST /v1/sessions/*/holds` | `api-gateway application.yml:103-106` |
| Advisory lock | Khoá theo (user, session) | `JdbcSeatRepository.java:28-35` |
| Cổng Redis | Script Lua nguyên tử, all-or-none, TTL = hold TTL. Fail-closed. | `RedisAvailabilityGate.java` |
| Khoá dòng | `FOR UPDATE` theo thứ tự id (tránh deadlock); `SKIP LOCKED` cho cấp phát theo khu | `JdbcSeatRepository.java:54-146` |
| Cập nhật có điều kiện | Mọi chuyển trạng thái đều `UPDATE … WHERE status = <trạng thái trước>` | `JdbcSeatRepository.java:148-176`; `JdbcSeatHoldRepository.java:77-90` |
| Ràng buộc DB | `uq_hold_item_active`, `ck_seat_status`, `ck_holder_matches_status`, `uq_seat_code` | `V0100__inventory.sql:87-96, 142` |
| Phát vé | `tickets.order_item_id UNIQUE` | `ticketing V0100__ticketing.sql:41-50` |
| Hết hạn | `ExpireHoldsJob` chạy mỗi 10 s, `claimExpired … FOR UPDATE SKIP LOCKED` | `ExpireHoldsJob.java:57-74`; `HoldExpiryScheduler.java:30`; `JdbcSeatHoldRepository.java:95-110` |

### 3.3 TTL và các cửa sổ thời gian

- **Hold TTL:** cột `session_inventory.hold_ttl_seconds`, mặc định 600 s, ràng buộc 60–3600 (`V0100__inventory.sql:39,47`). Khoá Redis có cùng TTL.
- **Worker dọn hold hết hạn:** chu kỳ 10 s. Ghế có thể còn HELD tới khoảng 10 s sau `expires_at`; đo thực tế là 9,9 s.
- **Thanh toán:** cửa sổ 15 phút do ordering quản lý. Sau khi đặt chỗ, ghế ở trạng thái RESERVED và worker hết hạn hold **không** nhả ghế RESERVED (`HoldLifecycleIT`).

### 3.4 Máy trạng thái ghế (`session_seats.status`)

```
AVAILABLE ──hold──► HELD ──reserve (tạo đơn)──► RESERVED ──settle (đã thanh toán)──► SOLD
    ▲                 │                             │
    └──release/expire─┘                             └──order closed / cancelled──► AVAILABLE
BLOCKED: không bao giờ vào đường giữ chỗ
```

Mobile và web vẽ RESERVED giống HELD ("Đang được giữ").

## 4. Cơ chế realtime: Hybrid (WebSocket + polling dự phòng)

| Bước | Chi tiết | File |
|---|---|---|
| Phát | Inventory publish **sau commit** khi giữ hoặc nhả chỗ. Riêng `ExpireHoldsJob` publish **trong** giao dịch, xem BUG-03. | `PlaceHoldHandler.java:184`, `ReleaseHoldHandler.java:23-29`, `ExpireHoldsJob.java:65-68` |
| Truyền | RabbitMQ fanout `nexaticket.availability`, không qua outbox (dữ liệu tạm, mất được) | `RabbitAvailabilityPublisher.java` |
| Gộp | `UpdateCoalescer` gộp mỗi 200 ms: nhiều thay đổi chỉ gửi 1 message mang version mới nhất | `RT/application/UpdateCoalescer.java` |
| Đẩy | `SessionRegistry` theo suất; message chỉ mang version, không mang ghế | `SeatMapWebSocketHandler.java:66-99` |
| Client | `subscribeSeatAvailability`: lọc theo `eventSessionId`; tự nối lại với backoff 1 s → 30 s | `SDK/realtime/seat-availability.ts:32-86` |
| Web | `useSeatMap`: nhận message → invalidate query → GET kèm ETag. Poll 5 s khi mất WebSocket, 30 s khi đang nối. | `SDK/hooks/inventory.ts:20-72` |
| Mobile | Cùng hàm subscribe, cùng nhịp poll 5 s / 30 s | `apps/mobile/app/(customer)/booking/[sessionId].tsx:45-47, 123, 132-141` |
| Địa chỉ WebSocket | `realtimeUrlFromApi`: lấy host của API, đổi sang `ws(s)`, **cổng 8100** | `SDK/realtime/seat-availability.ts:105-112` |

> **Ghi chú triển khai:** không có route nginx nào cho `/ws` hay cổng 8100 (`deploy/nginx/nexaticket.conf`). Gateway cũng không route `/ws`. Biến `NEXT_PUBLIC_REALTIME_URL` / `EXPO_PUBLIC_REALTIME_URL` không được đặt. Vì vậy, ngoài môi trường localhost (điện thoại qua tunnel, production), client **chỉ còn poll 5 s**. Xem BUG-02.

## 5. Mô hình sơ đồ ghế

- **Catalog:**
  - Sân khấu: `stage_shape` RECTANGLE / CIRCLE / THRUST, kèm `x, y, width, height` (V0102).
  - Mỗi khu: `kind` SEATED / STANDING; `row_count × seats_per_row` hoặc `capacity`.
  - Hình học khu: `layout_shape` GRID / ARC / TABLE, `origin`, `rotation`, `inner_radius`, góc bắt đầu/kết thúc (V0102, V0106).
- **Sinh toạ độ:** `FloorPlan.java:70-90` duyệt từng hàng/ghế, gọi `ZoneLayout.seatPosition`, rồi đưa toạ độ vào payload `SessionPublished`. Inventory materialize thành từng dòng `session_seats` kèm `pos_x/pos_y` (`JdbcSessionMaterializer.java`).
- **Không hardcode:**
  - Web `SeatMapCanvas` và mobile `FloorPlanPreview` tính khung nhìn từ `bounds`, đường bao khu và toạ độ ghế.
  - Sân khấu vẽ từ tâm `stage.x/y`.
  - Tên khu lấy từ dữ liệu.
- **Giới hạn mô hình:**
  - Mỗi khu là hình chữ nhật đều (mọi hàng cùng số ghế).
  - Không chặn được từng ghế riêng lẻ: cờ `blocked` luôn `false` ở `SessionPublishedPayload.java:135`.
  - Muốn có hàng dài ngắn khác nhau thì phải tách thành nhiều khu.
- **Khoá sửa:**
  - `ConfigureVenueZonesHandler.java:74-77`: địa điểm đã có sự kiện **không phải DRAFT** ⇒ `VENUE_IN_USE`.
  - Gỡ bán (`UNPUBLISHED`) cũng không mở khoá, vì truy vấn là `status <> 'DRAFT'` (`JdbcEventRepository.java:220`).
