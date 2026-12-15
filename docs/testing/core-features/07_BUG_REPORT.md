# 07 — Báo cáo lỗi

Mức độ:

- **Critical:** bán trùng hoặc bán vượt, mất tiền.
- **High:** sai trạng thái nhìn thấy được, mất khả năng bán, hoặc vi phạm yêu cầu trọng tâm.
- **Medium:** rủi ro tiềm ẩn hoặc thiếu tính năng.
- **Low:** nhỏ.

**Không phát hiện lỗi Critical:** không có bán trùng ghế, không bán vượt sức chứa, không phát vé trùng.

---

## BUG-01 — High — Redis gián đoạn để lại khoá mồ côi: ghế "còn trống" nhưng không ai giữ được trong khoảng 10 phút

| Mục | Nội dung |
|---|---|
| File / dòng | `inventory-service/.../application/command/PlaceHoldHandler.java:209-216` (bắt `GateUnavailableException` rồi ném lỗi, **không dọn khoá**); `.../infrastructure/redis/RedisAvailabilityGate.java:60-71` (Lua `SET … EX ttl`). |
| Nguyên nhân | Client Redis (Lettuce, `timeout: 1s`) hết thời gian chờ khi Redis treo. Nhưng lệnh `EVALSHA` **đã nằm trong buffer TCP và hàng đợi của Redis**. Khi Redis chạy lại, script vẫn thực thi và `SET` khoá `hold:{session}:seat` với TTL bằng hold TTL (mặc định 600 s). Phía ứng dụng đã rollback và trả `INVENTORY_UNAVAILABLE`. `releaseGateOnRollback` chỉ được đăng ký **sau khi** `tryAcquire` thành công (dòng 223), nên không ai xoá khoá. `ExpireHoldsJob` chỉ dọn hold có trong DB, nên cũng không dọn khoá này. |
| Tái hiện | `CoreFeaturesAuditIT.redis_gian_doan_lap_lai`: `docker pause` Redis → gửi giữ 1 ghế → nhận `INVENTORY_UNAVAILABLE` → `unpause` → chờ 2 s → kiểm khoá → giữ lại cùng ghế. |
| Kết quả thực tế | **20/22 lần** có khoá mồ côi, TTL khoảng 598 s. DB: ghế `AVAILABLE`, nên sơ đồ hiển thị "còn trống". Mọi lệnh giữ ghế đó trả **409 `SEAT_UNAVAILABLE`** cho tới khi khoá hết hạn. Ghế khác vẫn giữ được bình thường. |
| Kết quả mong đợi | Sau khi Redis hồi phục, ghế AVAILABLE trong DB phải giữ được ngay. |
| Ảnh hưởng | Không bán trùng. Nhưng trong đợt mở bán, một lần Redis chập chờn vài giây có thể "đóng băng" mọi ghế đang được bấm lúc đó trong 10 phút: mất doanh thu, và giao diện báo sai. |
| Bằng chứng | `evidence/CoreFeaturesAuditIT-full.log` (`AUDIT\|REDIS_DOWN\|…orphan_key=true…retry_same_seat=SEAT_UNAVAILABLE…db_seat0_available=1`, `REDIS_DOWN_SUMMARY…orphan_after_2s=10`); `evidence/CoreFeaturesAuditIT-redis-repeat.log` (9/10); `evidence/CoreFeaturesAuditIT.log` (lần phát hiện đầu). |
| Cách sửa đề xuất | 1. Khi bắt `GateUnavailableException`, đăng ký dọn khoá **có điều kiện chủ sở hữu** (Lua: `if GET key == holdId:userId then DEL`), thử lại sau vài giây. 2. Hoặc: khi Lua báo ghế bận nhưng DB cho thấy ghế `AVAILABLE` và không có hold ACTIVE, coi khoá là rác: xoá có điều kiện rồi thử lại một lần. 3. Thêm job đối soát định kỳ: quét khoá `hold:{session}:*` không có hold ACTIVE tương ứng. 4. Thêm `CoreFeaturesAuditIT.redis_gian_doan_lap_lai` vào bộ IT chính thức làm test hồi quy. |

## BUG-02 — High — Realtime không đi được ra ngoài localhost: mobile thật và production chỉ poll 5 s

| Mục | Nội dung |
|---|---|
| File / dòng | `frontend packages/ts-sdk/src/realtime/seat-availability.ts:105-112` (`realtimeUrlFromApi` luôn ghép **cổng 8100** vào host của API); `deploy/nginx/nexaticket.conf:29-245` (không có `location /ws/`, không có server cho realtime); `deploy/compose/prod.yml:341-354` (realtime-gateway không publish cổng; api-gateway là "cửa duy nhất"); `apps/mobile/app/(customer)/booking/[sessionId].tsx:45-47` và `apps/web-customer/src/components/SeatPicker.tsx:88` (`*_REALTIME_URL` không được đặt ở đâu). |
| Nguyên nhân | Cấu hình triển khai thiếu đường vào WebSocket. Client suy ra `wss://<host-API>:8100`. Qua ngrok, Cloudflare tunnel hoặc nginx, cổng này không mở. |
| Tái hiện | `new WebSocket('wss://<ngrok-API>:8100/ws/sessions/<id>')` lỗi sau 2,7 s. `wss://<ngrok-API>/ws/sessions/<id>` (cổng 443) cũng lỗi, vì gateway không route `/ws`. |
| Kết quả thực tế | `onStatus(false)` ⇒ client chạy poll 5 s. APK hoặc iPhone thật dùng API qua ngrok nên **không có realtime**. Production theo `prod.yml` + nginx cũng vậy. |
| Kết quả mong đợi | Web và mobile ở môi trường thật nhận đẩy realtime (khoảng 150 ms), giống localhost. |
| Ảnh hưởng | Yêu cầu "đồng bộ realtime giữa Website và Mobile App" chỉ đạt ở localhost. Ở môi trường demo trên điện thoại, giao diện có thể cũ tới 5 s (không gây bán trùng). |
| Cách sửa đề xuất | 1. Nginx: thêm `location /ws/ { proxy_pass http://127.0.0.1:8100; proxy_http_version 1.1; proxy_set_header Upgrade $http_upgrade; proxy_set_header Connection "upgrade"; proxy_read_timeout 1h; }` trong `api.concertth.site`, publish `127.0.0.1:8100` trong `prod.yml`. 2. Đặt `NEXT_PUBLIC_REALTIME_URL=wss://api.concertth.site` và `EXPO_PUBLIC_REALTIME_URL` (biến EAS). 3. Sửa `realtimeUrlFromApi`: khi API là https và cổng mặc định, dùng cùng host, không thêm `:8100`. 4. Demo bằng điện thoại: mở thêm tunnel cho cổng 8100 và đặt `EXPO_PUBLIC_REALTIME_URL`. |

## BUG-03 — Medium — `ExpireHoldsJob` publish sự kiện và xoá khoá Redis trước khi commit

| Mục | Nội dung |
|---|---|
| File / dòng | `inventory-service/.../application/command/ExpireHoldsJob.java:65-68` (trong `@Transactional runOnce()`). `PlaceHoldHandler.java:184` và `ReleaseHoldHandler.java:23-29` thì dùng `afterCommit`. |
| Nguyên nhân | Không đăng ký `TransactionSynchronization.afterCommit` như hai handler kia. |
| Tái hiện | Chưa tái hiện được (TC-RT-17). Cửa sổ rủi ro là khoảng thời gian từ lúc publish tới lúc commit lô (tối đa 200 hold một lô). |
| Thực tế | Theo mã: client nhận version mới, GET ngay, có thể đọc bản chưa commit (ghế vẫn HELD), rồi không nhận thêm sự kiện nào, phải chờ poll 30 s. Nếu giao dịch rollback sau khi đã xoá khoá Redis, chỉ mất lớp lọc nhanh; DB vẫn đúng. |
| Mong đợi | Publish và xoá khoá sau commit. |
| Cách sửa | Gom danh sách `(sessionId, version, seatIds)` rồi chạy trong `afterCommit`. |

## BUG-04 — Medium — Không có ràng buộc DB chống hai vé hợp lệ cho cùng `session_seat_id`

| Mục | Nội dung |
|---|---|
| File / dòng | `ticketing-service/.../db/migration/ticketing/V0100__ticketing.sql:46-58`: `tickets.session_seat_id UUID NOT NULL` không có unique index. Chỉ `order_item_id` là UNIQUE. |
| Nguyên nhân | Bất biến "1 ghế, 1 vé" chỉ được bảo đảm ở inventory (một hold ACTIVE, chuyển trạng thái có điều kiện). |
| Thực tế | Không phát hiện vé trùng nào. Đây là lỗ hổng phòng thủ nhiều lớp (defense in depth), không phải lỗi đang xảy ra. |
| Mong đợi | Ticketing tự chặn được nếu dữ liệu đầu vào sai, ví dụ do lỗi tích hợp tương lai. |
| Cách sửa | `CREATE UNIQUE INDEX uq_ticket_seat_valid ON tickets(session_seat_id) WHERE status IN ('VALID','CHECKED_IN')` (theo enum trạng thái thực tế của bảng). |

## BUG-05 — Medium — Trình sơ đồ chưa hỗ trợ hàng có số ghế khác nhau trong một khu, và chưa chặn được ghế lẻ

| Mục | Nội dung |
|---|---|
| File / dòng | `catalog-service/.../domain/model/FloorPlan.java:70-90` (`rows × seatsPerRow` đều); ràng buộc `venue_zones.ck_zone_shape`; `SessionPublishedPayload.java:135` (`blocked` luôn `false`). |
| Thực tế | Khán phòng có hàng ngắn dần, lối đi giữa hoặc ghế hỏng phải mô phỏng bằng nhiều khu. Không có cách đánh dấu một ghế không bán. |
| Cách sửa | Cho phép `rowLengths[]` mỗi khu, hoặc danh sách `excludedSeats`; truyền `blocked=true` vào payload; thêm thao tác chặn ghế trong `FloorPlanEditor`. |

## BUG-06 — Medium — Giao diện khách không chọn được ghế định danh

| Mục | Nội dung |
|---|---|
| File / dòng | `web-customer/src/components/SeatPicker.tsx`; `apps/mobile/app/(customer)/booking/[sessionId].tsx`. Cả hai chỉ có `seatedZones` / `standing` theo số lượng. |
| Thực tế | API `seatIds` có sẵn và đã được kiểm thử kỹ, nhưng người dùng chỉ chọn được khu + số lượng; hệ thống tự cấp ghế gần sân khấu. |
| Ảnh hưởng | Nếu đề cương yêu cầu "chọn ghế trên sơ đồ" thì mới đạt một phần. |
| Cách sửa | Cho chạm từng ghế trên `SeatMapCanvas` / `FloorPlanPreview` khi phóng to vào một khu; gửi `seatIds`. |

## BUG-07 — Low — Nhả khoá Redis không kiểm chủ sở hữu

| Mục | Nội dung |
|---|---|
| File / dòng | `RedisAvailabilityGate.java:75-88`: `DEL` vô điều kiện, dù giá trị khoá là `holdId:userId`. |
| Ảnh hưởng | Trong cửa sổ hẹp (khoá cũ hết TTL, người mới vừa đặt khoá, worker xoá khoá), có thể xoá nhầm khoá của người khác. DB vẫn chặn (đã kiểm ở TC-CC-17 và TC-CC-23), nên chỉ mất lớp lọc nhanh. |
| Cách sửa | Lua compare-and-delete theo `holdId`. |

## BUG-08 — Low — Thông báo `VENUE_IN_USE` gây hiểu nhầm

| Mục | Nội dung |
|---|---|
| File / dòng | `ConfigureVenueZonesHandler.java:76` ("rút sự kiện xuống trước") so với `JdbcEventRepository.java:220` (`status <> 'DRAFT'`). |
| Thực tế | Gỡ bán (UNPUBLISHED) không mở khoá sửa sơ đồ. Hành vi đúng, nhưng thông báo sai. |
| Cách sửa | Đổi thông báo: "Địa điểm đã có sự kiện từng mở bán, không thể sửa sơ đồ. Hãy tạo địa điểm mới." |

## BUG-09 — Low — Web không GET lại ngay khi WebSocket nối lại

| Mục | Nội dung |
|---|---|
| File / dòng | `packages/ts-sdk/src/hooks/inventory.ts:55-69`: `onStatus` chỉ đổi `refetchInterval`. Mobile thì GET ngay, vì `live` nằm trong deps của effect (`[sessionId].tsx:123-127`). |
| Ảnh hưởng | Sự kiện trong lúc mất kết nối bị mất. Web dựa vào lần poll 5 s trong lúc mất kết nối, nên dữ liệu có thể cũ tối đa khoảng 5 s. |
| Cách sửa | Trong `onStatus(true)`, gọi `invalidateQueries` cho sơ đồ. |

## BUG-10 — Low — Nút chat nổi đè góc khung sơ đồ ở 375 px

Trang sự kiện, xem `evidence/shots/web-event-seatmap-375.png`. Nút không che nhãn khu. Có thể chừa khoảng đệm dưới cho khung sơ đồ trên mobile web.

## BUG-11 — Medium — ĐÃ SỬA (2026-12-15) — Trang đặt vé web ở khổ điện thoại: thanh mua che sơ đồ, ô mã khuyến mãi bị bóp

| Mục | Nội dung |
|---|---|
| File | `apps/web-customer/src/components/SeatPicker.tsx` cùng CSS của thanh mua (phần tử `position: sticky` chứa "Tạm tính / Giữ chỗ và thanh toán"). |
| Tái hiện | Đăng nhập customer, mở `/booking/9516839b-…?event=nha-hat-kich-idecaf-12-ba-mu-2` ở khung 375×812. |
| Thực tế | Thanh mua dính đáy cao 268 px, khoảng 1/3 màn hình. Thanh gồm dòng hướng dẫn, ô mã khuyến mãi, ô đồng ý điều khoản, số tiền và nút, nên che nửa dưới sơ đồ khi cuộn. Ô nhập mã khuyến mãi chỉ rộng **26 px**: chữ "Áp dụng" chiếm hết chỗ. Ở 768 và 1440 px không bị (341 px và 199 px). |
| Mong đợi | Ở khổ hẹp, thanh dính đáy chỉ giữ số tiền và nút. Mã khuyến mãi và điều khoản đặt trong luồng trang, hoặc thu gọn được. Ô nhập chiếm phần còn lại của hàng (`flex: 1; min-width: 0`). |
| Ghi chú | Huy hiệu "N" ở góc dưới trái là công cụ dev của Next.js, chỉ có khi chạy `next dev`; bản build production không có. Mobile app (Expo) không bị lỗi này, vì đã sửa riêng màn hình đặt vé. |
| Bằng chứng | `evidence/shots/web-booking-375-viewport-1.png`, `web-booking-375.png` |
| Nguyên nhân | Trong lưới hai cột của thanh dính đáy (`@media (max-width: 1000px)`), khối mã khuyến mãi không được gán cột nên rơi vào ô hẹp; dòng "N vé đã chọn" và nút "Bỏ hết" mỗi thứ chiếm một hàng. |
| Cách sửa (được người dùng duyệt sửa trước khi quay demo) | Chỉ đổi giao diện, không đụng logic. `booking.module.css`: khối mã chiếm trọn một hàng; "N vé đã chọn" và "Bỏ hết" chung một hàng; ở ≤ 720 px ẩn ô mã khi chưa chọn vé (lúc đó nút "Áp dụng" vốn bị khoá) và thu chữ điều khoản xuống 12 px. `SeatPicker.tsx`: thêm thuộc tính `data-empty` cho thanh. |
| Kiểm tra lại | `scripts/bug11-booking-bar.mjs` → `evidence/bug11-booking-bar.json`. 375×812: ô mã **210 px** (trước 26 px); thanh cao 191 px (24%) khi chưa chọn vé, 247 px (30%) khi đã chọn — trước là 268 px (33%). 390×844: 23% / 29%, ô mã 225 px. 768 và 1440: ô mã 579 px và 199 px, không đổi bố cục khác. Không tràn ngang ở cả 4 khổ; nút "Giữ chỗ và thanh toán" luôn trong khung nhìn. `tsc --noEmit` đạt. Ảnh: `shots/bug11-after-{375,390,768,1440}-{empty,picked}.png`. |
| Còn lại | Thanh vẫn chiếm khoảng 30% màn 375 px khi đã chọn vé (trang vẫn cuộn được để xem phần bị che). Huy hiệu "N" là công cụ dev, không có ở production. |

---

## Vấn đề môi trường (không phải lỗi mã nguồn)

| Mã | Mô tả |
|---|---|
| ENV-01 | **Đã xử lý ngày 2026-12-15** bằng `start-mobile.sh` (tunnel mới), sau đó chạy lại TC-RT-16 và TC-SM-13. Mô tả gốc: tunnel cloudflared kiểu quick tunnel của Keycloak, Expo và media đã hết hạn ("Tunnel not found"). `KEYCLOAK_ISSUER` của web-customer trỏ vào tunnel đó, nên đăng nhập web trả `error=Configuration`. Điều này chặn TC-SM-13 và TC-RT-16. Cần chạy lại `start-mobile.sh` hoặc trả issuer về `localhost:8081` để test web có đăng nhập. |
| ENV-02 | Chưa cài k6; chỉ có 4 tài khoản Keycloak dev (không có quyền admin để tạo thêm). |
