# 05 — Kết quả audit sơ đồ ghế

- **Script:** [scripts/seatmap-e2e.mjs](scripts/seatmap-e2e.mjs).
- **Bằng chứng:**
  - `evidence/seatmap-e2e.json`, `evidence/seatmap-e2e.stderr.log`;
  - `evidence/web-seatmap-screens.json`;
  - `evidence/shots/*`.
- **Dữ liệu test tạo qua API quản trị thật** (tổ chức `chu-to-chuc`):
  - địa điểm `QA-AUDIT Venue mxof2wpf`;
  - sự kiện `qa-audit-seat-map-mxof2wpf` với 2 suất.
- Sau khi test, sự kiện đã được **gỡ bán rồi huỷ**. Hệ thống không cho xoá sự kiện đã từng bán (409 `INVALID_EVENT_STATE`), và không có API xoá địa điểm. Vì vậy địa điểm QA và sự kiện ở trạng thái CANCELLED **còn lại** trong DB local.

## 1. Khả năng hỗ trợ (đối chiếu mã nguồn và chạy thực tế)

| Tính năng | Hỗ trợ? | Bằng chứng |
|---|---|---|
| Tạo sơ đồ từ cấu hình động | Có | `PUT /venues/{id}/zones` nhận sân khấu và danh sách khu. Toạ độ ghế được **sinh** từ cấu hình (`FloorPlan.java:70-90`). |
| Hình dạng sân khấu | RECTANGLE / CIRCLE / THRUST | `OrganizationSeatingController.java:322-327` |
| Nhiều khu, nhiều hình dạng | GRID (xoay tự do), ARC (cung tròn), TABLE (bàn tiệc), STANDING | Đã tạo 5 khu cùng lúc: 200 OK |
| Nhiều hàng, số ghế khác nhau | **Một phần.** Mỗi khu là `rowCount × seatsPerRow` đều nhau. Hàng dài ngắn khác nhau phải tách thành khu riêng. | `venue_zones.ck_zone_shape`; `FloorPlan.java:75` |
| Nhiều hạng vé, mức giá | Có: mỗi (suất, khu) một hạng vé và một giá | Inventory trả giá theo khu: ARC 120k / VIP 110k / WING 130k / TBL 140k |
| Ghế định danh | Có ở API và DB (`seatIds`, `seat_code` dạng `ZONE-row-seat`) | `HoldController.java:46-47` |
| Chọn ghế định danh trên giao diện | **Không.** Web và mobile chỉ chọn khu + số lượng. | `SeatPicker.tsx`; mobile `[sessionId].tsx` |
| Vé theo khu (hệ thống tự chọn chỗ gần sân khấu) | Có | `JdbcSeatRepository.allocateSeatedInZone`; `SeatedZoneHoldIT` |
| Vé đứng theo sức chứa | Có | khu GA `capacity` 25 → inventory `standingZones[GA].capacity = 25` |
| Chặn từng ghế (hỏng, lối đi) | **Không** từ giao diện quản trị. Cờ `blocked` luôn `false`. | `SessionPublishedPayload.java:135` |
| Quản lý sức chứa | Có: sức chứa = tổng ghế + sức chứa đứng; trần mua mỗi suất | — |
| Nhiều suất chung địa điểm, trạng thái độc lập | Có: `session_seats` theo `event_session_id` | Xem TC-SM-05 |
| Khung mẫu của nền tảng (template) | Có | `PlatformTemplateController`; `concert_templates*` |

## 2. Test case

| Test Case ID | Requirement ID | Preconditions | Test Data | Test Steps | Expected Result | Actual Result | Evidence | Status |
|---|---|---|---|---|---|---|---|---|
| TC-SM-01 | RQ-SM-01 | Đăng nhập organizer | Sân khấu THRUST (50,10,30×8); VIP GRID 3×8; ARC 4×12 (bán kính trong 22, góc 30–150°); WING GRID 10×3 xoay 90°; TBL TABLE 4×6; GA đứng 25 | Tạo địa điểm, `PUT zones`, `GET floor-plan` | 5 khu; số ghế = hàng × ghế; mọi ghế có toạ độ riêng; sân khấu trả đúng | 200. Số ghế VIP 24, ARC 48, WING 30, TBL 24, GA 0 (đúng kỳ vọng). Số toạ độ khác nhau = số ghế ở mọi khu. Sân khấu trả về đúng `{THRUST,50,10,30,8}`. | `seatmap-e2e.json` step 2–3 | PASS |
| TC-SM-02 | RQ-SM-02, RQ-SM-03 | TC-SM-01 | 1 sự kiện, 2 suất, 5 hạng vé/suất | Tạo sự kiện, suất, hạng vé; publish | Publish được; inventory materialize | publish 200 | step `publish` | PASS |
| TC-SM-03 | RQ-SM-05 | TC-SM-02 | — | So từng ghế inventory (`GET /v1/sessions/{id}/seats`) với mặt bằng catalog theo `seatCode` | 126 ghế ngồi khớp toạ độ; GA 25 | 126 = 126; **0 lệch toạ độ**; GA capacity 25; giá đúng theo khu | step `inventory vs catalog` | PASS |
| TC-SM-04 | RQ-SM-05 | TC-SM-02 | — | `GET /v1/events/{slug}/floor-plan` (public) so với bản admin | Cùng tập khu | Public chỉ trả **đường bao khu**, không kèm ghế (thiết kế: toạ độ ghế lấy từ inventory). Script so cả số ghế nên báo `sameZones:false`. Đối chiếu tay trên sự kiện IDECAF: cùng mã khu. | step `public floor plan`; `PublicCatalogController.java:135-153` | PASS (theo thiết kế) |
| TC-SM-05 | RQ-SM-04 | 2 suất cùng địa điểm | Ghế `ARC-1-1` | Customer giữ ghế ở suất 1; đọc ghế cùng mã ở suất 2 | Suất 1 HELD, suất 2 AVAILABLE | HELD / AVAILABLE | step `independent session state` | PASS |
| TC-SM-05b | RQ-SM-04 | qa-fixture 2 suất | 40 lần giữ / nhả ở suất 0001 | Client WebSocket của suất 0002 lắng nghe | Suất 0002 không nhận sự kiện nào | 0 sự kiện | `realtime-latency.json` `crossSessionEventsOnS2Client: 0` | PASS |
| TC-SM-06 | RQ-SM-06 | Sự kiện đã publish, có người đang giữ chỗ | VIP 3 hàng → 1 hàng | `PUT zones` | Bị từ chối; inventory không mất ghế | 409 `VENUE_IN_USE`; VIP vẫn 24 ghế trong inventory | step `edit layout after publish` | PASS |
| TC-SM-07 | RQ-SM-06 | Sự kiện đã gỡ bán (UNPUBLISHED) | — | Đọc mã khoá sửa | Gỡ bán **không** mở khoá (truy vấn là `status <> 'DRAFT'`) | Đúng. Nhưng thông báo lỗi lại bảo "rút sự kiện xuống trước", gây hiểu nhầm. | `ConfigureVenueZonesHandler.java:74-77`; `JdbcEventRepository.java:220` | PASS (BUG-08 Low về thông báo) |
| TC-SM-08 | RQ-SM-01 | — | grep các giá trị hardcode | Đọc `SeatMapCanvas.tsx`, `FloorPlanPreview.tsx`, `FloorPlanEditor.tsx` | Toạ độ, khung nhìn, tên khu lấy từ dữ liệu | Khung nhìn tính từ `bounds` cùng đường bao thật; sân khấu vẽ từ tâm `stage.x/y`; tên và giá khu lấy từ API. Không có mã khu hay toạ độ cố định. | `SeatMapCanvas.tsx:123-162, 424, 550-566`; `FloorPlanPreview.tsx:49-82` | PASS |
| TC-SM-09 | RQ-SM-05 | Sự kiện IDECAF (2 khu) | 375 / 768 / 1440 px | Playwright mở trang sự kiện, chụp sơ đồ | Sân khấu cân giữa, nhãn khu đủ, không tràn ngang | Nhãn "SÂN KHẤU", "Khu A…350.000 ₫", "Khu B 300.000 ₫" đủ ở cả 3 kích thước; 0 tràn ngang. Ở 375 px, nút chat nổi đè góc dưới phải khung sơ đồ (không che nhãn). | `web-seatmap-screens.json`; `shots/web-event-seatmap-{375,768,1440}.png` | PASS (ghi chú Low) |
| TC-SM-10 | RQ-SM-05 | iOS Simulator (iPhone 18 Pro) | Màn đặt vé mobile | Build Simulator, chụp | Sân khấu cân, nhãn "còn N", thanh dưới không che nội dung | Đạt (ảnh chụp lúc sửa giao diện mobile trước đợt audit) | `shots/mobile-ios-sim1..3.png` | PASS |
| TC-SM-11 | RQ-SM-02 | — | — | Chọn ghế định danh trên web hoặc mobile | Có UI chọn từng ghế | Không có, chỉ chọn khu + số lượng | `SeatPicker.tsx` | PARTIAL (BUG-06) |
| TC-SM-12 | RQ-SM-01 | — | — | Tạo khu có hàng dài ngắn khác nhau, hoặc chặn một ghế | Hỗ trợ | Không hỗ trợ trong một khu; không chặn được ghế lẻ | `FloorPlan.java:75`; `SessionPublishedPayload.java:135` | PARTIAL (BUG-05) |
| TC-SM-13 | RQ-SM-05, RQ-RT-05 | Customer đăng nhập (chạy lại sau khi khởi động lại tunnel) | Trang đặt vé IDECAF ở 375×812 (mobile, touch), 768×1024, 1440×900 | Chụp theo khung nhìn; đo kích thước thanh mua và ô mã khuyến mãi | Sân khấu cân, nhãn khu đủ, thanh dưới không che nội dung, ô nhập dùng được | 1440 và 768: đạt (ô mã 199 px và 341 px; sơ đồ, nhãn "còn N" đủ). **375: thanh mua dính đáy cao 268 px (33% màn hình), che nửa dưới sơ đồ; ô mã khuyến mãi bị bóp còn 26 px, không gõ được; huy hiệu "N" của Next.js dev đè lên số tiền tạm tính.** Không tràn ngang ở cả 3 khổ. | `shots/web-booking-375-viewport-{0,1,2}.png`, `web-booking-1440-viewport.png`, `web-booking-768-viewport.png` | ~~PARTIAL (BUG-11)~~ → **PASS sau khi sửa BUG-11** (chạy lại `bug11-booking-bar.mjs`: 375 px ô mã 210 px, thanh 24% khi chưa chọn / 30% khi đã chọn; 768 và 1440 không đổi) |

## 3. Kết luận

Sơ đồ ghế **thực sự linh hoạt, không hardcode**:

- Mặt bằng sinh từ cấu hình (sân khấu, khu GRID/ARC/TABLE/đứng, xoay, cung).
- Toạ độ ghế khớp tuyệt đối giữa catalog và inventory: 126/126.
- Các suất độc lập với nhau.
- Có khoá sửa sơ đồ sau khi đã mở bán.

Giới hạn:

- Mỗi khu là lưới đều (mọi hàng cùng số ghế).
- Không chặn được ghế lẻ.
- Giao diện khách chưa cho chọn từng ghế.
