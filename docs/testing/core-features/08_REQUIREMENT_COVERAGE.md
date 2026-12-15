# 08 — Độ phủ yêu cầu

| Requirement ID | Yêu cầu | Test case | Môi trường | Trạng thái | Ghi chú |
|---|---|---|---|---|---|
| RQ-CC-01 | Không có 2 khách cùng giữ hợp lệ 1 ghế | TC-CC-01…10, 16, 17 | IT + LIVE | **PASS** | Hơn 7000 request tranh chấp, 0 bán trùng |
| RQ-CC-02 | Không bán vượt sức chứa (khu ngồi theo số lượng, vé đứng) | TC-CC-08, 11, 12 | IT + LIVE | **PASS** | Khu 5 chỗ: luôn 4 ghế giữ + 1 trống; khu đứng phát đúng sức chứa |
| RQ-CC-03 | Không phát vé trùng khi callback lặp | TC-CC-20 | IT | **PASS (IT)**; live NOT VERIFIED | Có lỗ hổng phòng thủ nhiều lớp BUG-04 (Medium) |
| RQ-CC-04 | Không mâu thuẫn trạng thái đơn / ghế / thanh toán | TC-CC-18, 19 | IT | **PASS (IT)**; live NOT VERIFIED | payOS không có sandbox |
| RQ-CC-05 | TTL giữ chỗ, tự nhả, huỷ giữ chỗ | TC-CC-13, 14, 16, 17 | IT + LIVE | **PASS** | Nhả sau ≤ 10 s quá hạn |
| RQ-CC-06 | An toàn khi hạ tầng lỗi | TC-CC-21, 22, 23, 24, 25 | IT | **PARTIAL** | An toàn về bán trùng (PASS). Nhưng **khả dụng sau khi Redis hồi phục thì FAIL** (BUG-01). Restart backend NOT VERIFIED. |
| RQ-CC-07 | Quyền sở hữu giữ chỗ | TC-CC-15, 26 | IT + LIVE | **PASS** (API) / PARTIAL (khoá Redis, BUG-07) | |
| RQ-SM-01 | Sơ đồ tạo từ cấu hình động, không hardcode | TC-SM-01, 08, 12 | LIVE + mã | **PASS** | Giới hạn: khu là lưới đều, không chặn ghế lẻ (BUG-05) |
| RQ-SM-02 | Ghế định danh + vé theo khu + vé đứng | TC-SM-02, 11 | LIVE | **PARTIAL** | API và DB đủ; UI chưa chọn được từng ghế (BUG-06) |
| RQ-SM-03 | Nhiều hạng vé và mức giá | TC-SM-02, 03 | LIVE | **PASS** | |
| RQ-SM-04 | Nhiều suất chung địa điểm, trạng thái độc lập | TC-SM-05, 05b | LIVE | **PASS** | |
| RQ-SM-05 | Nhất quán Admin – DB – API – Web – Mobile | TC-SM-03, 04, 09, 10, 13 | LIVE + Simulator | **PASS** | Dữ liệu: 126/126 ghế khớp toạ độ |
| RQ-SM-06 | Bảo vệ khi sửa sơ đồ đã có khách | TC-SM-06, 07 | LIVE | **PASS** | BUG-08: thông báo lỗi gây hiểu nhầm |
| RQ-RT-01 | Đẩy trạng thái tới nhiều client | TC-RT-01…07, 10, 11, 13 | LIVE (localhost) | **PASS** | Khoảng 140 ms; SOLD live NOT VERIFIED |
| RQ-RT-02 | Mất kết nối và nối lại | TC-RT-08, 09 | LIVE | **PASS** | BUG-09 (web) Low |
| RQ-RT-03 | Không nhận nhầm sự kiện của suất khác | TC-RT-12 | LIVE | **PASS** | |
| RQ-RT-04 | Đồng bộ Web ↔ Mobile realtime | TC-RT-03, 14, 15, 16 | LIVE | **PARTIAL** | Đạt trên localhost: cùng mã client (khoảng 170 ms); giao diện web thật 112–297 ms. **FAIL trên điện thoại thật và cấu hình production (BUG-02).** |
| RQ-RT-05 | Màn hình chọn ghế nhiều kích thước (sân khấu, nhãn, footer) | TC-SM-09, 10, 13 | LIVE + Simulator | **PASS** | Trang sự kiện và app mobile đạt; trang đặt vé web đạt ở 375, 390, 768 và 1440 px sau khi sửa BUG-11 (trước khi sửa: PARTIAL). |

## Thống kê

18 yêu cầu được đánh giá.

| Trạng thái | Số yêu cầu | Danh sách |
|---|---|---|
| PASS | 15 | RQ-CC-01, 02, 03\*, 04\*, 05, 07 (phần API; phần khoá Redis có ghi chú BUG-07), RQ-SM-01, 03, 04, 05, 06, RQ-RT-01, 02, 03, 05 |
| PARTIAL | 3 | RQ-CC-06 (BUG-01), RQ-SM-02 (BUG-06), RQ-RT-04 (BUG-02) |
| FAIL (toàn bộ) | 0 | — |

\* PASS bằng integration test; phần chạy live chưa xác minh (payOS không có sandbox).

Một số yêu cầu PASS vẫn có phần nhỏ BLOCKED hoặc NOT VERIFIED, ghi ở cột "Ghi chú" phía trên. Ví dụ: trạng thái SOLD chạy live; restart backend.

## Ma trận test case (đếm theo từng dòng trong 02, 05, 06)

| Nhóm | Số TC | PASS | FAIL | PARTIAL | BLOCKED | NOT VERIFIED |
|---|---|---|---|---|---|---|
| Concurrency (02) | 27 | 24 | 1 | 1 | 0 | 1 |
| Seat map (05) | 14 | 12 | 0 | 2 | 0 | 0 |
| Realtime (06) | 17 | 13 | 2 | 1 | 0 | 1 |
| **Tổng** | **58** | **49** | **3** | **4** | **0** | **2** |

Ghi chú cách đếm:

- Concurrency gồm TC-CC-01…26 và một dòng gộp cho nhóm live TC-CC-01L…05L.
- TC-CC-18, 19, 20 tính PASS (bằng IT); phần live của 3 TC này chưa xác minh.
- **Tỷ lệ PASS: 49/58 = 84%** (TC-SM-13 chuyển PASS sau khi sửa BUG-11).
