# 09 — Kết luận cuối

## Phạm vi đã thực thi

| Hạng mục | Nội dung |
|---|---|
| IT mới viết trên Postgres và Redis cô lập | 11 test, mỗi kịch bản tranh chấp lặp 10 vòng với dữ liệu mới |
| IT có sẵn được chạy lại | 106 test thuộc 14 lớp (inventory, ordering, payment, ticketing) |
| Kiểm thử trên hệ thống local đang chạy | Hơn 2100 request: tranh chấp, nhiều ghế, idempotency, khu, TTL, quyền sở hữu |
| Đo realtime | 3 script, gồm 1 script chạy **mã client thật** của web và mobile |
| Tạo sơ đồ động qua API quản trị | 5 khu, 4 kiểu hình học, 2 suất |
| Ảnh chụp | 3 kích thước web, Simulator iOS |

## Không làm

- Không sửa mã nguồn chức năng. IT audit chỉ nằm trong **bản sao** backend; bản lưu ở `scripts/`.
- Ngoại lệ duy nhất, có duyệt của người dùng: sửa giao diện BUG-11 (CSS thanh mua và một thuộc tính `data-empty` trong `SeatPicker.tsx`), không đụng logic đặt vé.
- Không dùng tài khoản thật, không thanh toán thật.
- Không đụng production.

## Trả lời 10 câu hỏi

**1. Hệ thống có thực sự chống bán trùng ghế không?**

**Có.** Hơn 7000 request tranh chấp (IT và live, từ 2 tới 200 request đồng thời trên 1 ghế, lặp nhiều vòng) cho **0 bán trùng, 0 bán vượt**. Trạng thái DB và Redis nhất quán sau mỗi vòng.

Bảo vệ gồm nhiều lớp:
- advisory lock theo người dùng;
- cổng Redis nguyên tử, fail-closed;
- `SELECT … FOR UPDATE` và `UPDATE … WHERE status='AVAILABLE'`;
- unique index một phần `uq_hold_item_active`.

Ngay cả khi Redis mất sạch dữ liệu hoặc cổng Redis "mù", DB vẫn chặn (TC-CC-23, 24).

**2. Cơ chế chống bán trùng có điểm yếu nào?**

| Điểm yếu | Mức | Mô tả |
|---|---|---|
| BUG-01 | High | Redis treo rồi hồi phục để lại khoá mồ côi. Ghế "còn trống" nhưng không giữ được khoảng 10 phút. Là lỗi **khả dụng**, không phải bán trùng. |
| BUG-03 | Medium | Worker hết hạn publish sự kiện trước khi commit. |
| BUG-04 | Medium | Bảng vé không có ràng buộc 1 ghế = 1 vé hợp lệ (phòng thủ nhiều lớp). |
| BUG-07 | Low | Xoá khoá Redis không kiểm chủ sở hữu. |
| Hiệu năng | — | Pool DB 10 kết nối: p95 tăng lên 2,2 s ở mức 200 request đồng thời. |

**3. Đã kiểm thử thành công ở mức tải nào?**

- **Tới 200 request đồng thời** trên 1 ghế (live, gọi thẳng inventory, 5 vòng; IT, 10 vòng).
- **80–200 request đồng thời** trên các ghế khác nhau.
- Qua gateway: chỉ ở mức 2–10, do rate limit 5 rps/người với 4 tài khoản.
- **10.000 người dùng đồng thời: CHƯA kiểm thử.** Không được khẳng định.

**4. Có phát sinh race condition không?**

- Không có race dẫn tới bán trùng hoặc bán vượt, kể cả các kịch bản nhả hoặc hết hạn chạy đua với 50 người giành ghế.
- **Có 1 race về khả dụng** giữa timeout của client Redis và lệnh Lua còn trong hàng đợi (BUG-01). Tái hiện 20/22 lần.

**5. Có bán vượt sức chứa khu vực không?**

**Không.**
- Khu ngồi 5 chỗ với 20 người xin 2 vé, qua 10 vòng: luôn 2 người thắng, 4 ghế được giữ, 1 ghế trống.
- Khu đứng 30 chỗ / 60 người, 200 chỗ / 500 người, 10 chỗ / 16 request: phát đúng bằng sức chứa.

**6. Sơ đồ ghế có thực sự linh hoạt hay đang hardcode?**

**Linh hoạt, không hardcode.**
- Sân khấu có 3 hình dạng; khu có GRID (xoay), ARC, TABLE và vé đứng.
- Toạ độ ghế được sinh từ cấu hình, và khớp **126/126** giữa catalog và inventory.
- Web và mobile vẽ từ dữ liệu.

Giới hạn:
- Mỗi khu là lưới đều.
- Không chặn được ghế lẻ (BUG-05).
- Giao diện khách chưa chọn được ghế định danh (BUG-06).

**7. Website và Mobile App có đồng bộ realtime không?**

- **Trên localhost: có.** Hai client dùng chung mã `subscribeSeatAvailability` cùng thấy thay đổi sau khoảng 170 ms. Sự kiện được cô lập theo suất, có gộp, version tăng đơn điệu, và phục hồi khi nối lại.
- **Trên điện thoại thật và cấu hình production: không.** WebSocket cổng 8100 không có đường vào (BUG-02), nên hệ thống tự rơi về **poll 5 s**.
- Giao diện web thật (Chrome, customer đăng nhập) cập nhật "còn N" sau 112–297 ms khi người khác giữ ghế, và tự đúng lại sau khi mất mạng rồi có mạng lại (TC-RT-16, chạy lại sau khi khởi động lại tunnel).

**8. Những yêu cầu nào của giảng viên chưa đáp ứng (hoặc mới đạt một phần)?**

| Yêu cầu | Lý do |
|---|---|
| Realtime đồng bộ ở môi trường thật | BUG-02 |
| Chọn ghế định danh trên giao diện | BUG-06 |
| Sơ đồ có hàng dài ngắn khác nhau hoặc chặn ghế lẻ | BUG-05 |
| An toàn khả dụng khi Redis gián đoạn | BUG-01 |
| Kiểm thử tải ở mức hàng nghìn hoặc 10k người | Chưa chạy |
| Kiểm thử luồng thanh toán trên hệ thống thật | Chỉ có IT |

**9. Những lỗi nào bắt buộc phải sửa trước bảo vệ?**

1. **BUG-02 (High):** thêm đường WebSocket (nginx `/ws/` hoặc tunnel cổng 8100) và đặt `NEXT_PUBLIC_REALTIME_URL` / `EXPO_PUBLIC_REALTIME_URL`. Nếu demo bằng điện thoại mà không sửa, realtime sẽ chỉ là poll 5 s.
2. **BUG-01 (High):** dọn khoá Redis khi gặp `GateUnavailableException` (compare-and-delete), và thêm test hồi quy `redis_gian_doan_lap_lai`.
3. Nên sửa thêm, nếu kịp: BUG-03 (publish sau commit, vài dòng), BUG-04 (một unique index), BUG-08 (thông báo).
4. BUG-06 (chọn ghế định danh) bắt buộc **nếu** đề cương ghi "chọn ghế trên sơ đồ".
5. ~~BUG-11 (Medium)~~ **Đã sửa ngày 2026-12-15:** ô mã khuyến mãi ở 375 px rộng 210 px (trước 26 px), thanh mua còn 24–30% màn hình (trước 33%). Vẫn nên quay web ở khổ máy tính vì bố cục đầy đủ hơn.

**10. Đã đủ bằng chứng kỹ thuật để bảo vệ hai yêu cầu trọng tâm chưa?**

- **Chống bán trùng: đủ.** Có thiết kế nhiều lớp có trích dẫn mã, 117 IT (106 có sẵn và 11 mới), kiểm thử live với kiểm tra DB và Redis sau mỗi vòng, và log gốc trong `evidence/`. Cần nói rõ giới hạn tải đã đo (≤ 200 request đồng thời trên 1 máy) và lỗi khả dụng BUG-01.
- **Sơ đồ linh hoạt: đủ** cho phần cấu hình động và tính nhất quán dữ liệu.
- **Realtime: chưa đủ cho môi trường thật.** Bằng chứng hiện chỉ chứng minh được trên localhost. Cần sửa BUG-02 và chạy lại TC-RT-14/15/16 trước khi bảo vệ.

## Phân loại lỗi

| Mức | Lỗi |
|---|---|
| Critical | — (không có) |
| High | BUG-01 (khoá Redis mồ côi), BUG-02 (realtime không ra khỏi localhost) |
| Medium | BUG-03 (publish trước commit), BUG-04 (thiếu unique vé theo ghế), BUG-05 (sơ đồ lưới đều, không chặn ghế lẻ), BUG-06 (không chọn ghế định danh) |
| Medium (bổ sung, đã sửa) | BUG-11 (trang đặt vé web ở 375 px) |
| Low | BUG-07 (xoá khoá không kiểm chủ), BUG-08 (thông báo sai), BUG-09 (web không GET khi nối lại), BUG-10 (nút chat đè góc sơ đồ) |

## Dữ liệu test còn lại trong môi trường local

| Dữ liệu | Trạng thái |
|---|---|
| 2 suất QA `a0a0a0a0-…0001/0002` (chỉ trong `inventory_db`) | Không có hold nào đang ACTIVE. Có thể xoá bằng 5 câu `DELETE` đầu của `scripts/qa-fixture.sql`. |
| Địa điểm `QA-AUDIT Venue mxof2wpf` và sự kiện `qa-audit-seat-map-mxof2wpf` | Sự kiện đã **huỷ**. Không có API xoá. |
| Suất IDECAF `9516839b…` | Bài test giao diện web có giữ ghế (bằng tài khoản organizer) rồi trả lại ngay; bài kiểm tra BUG-11 chỉ chọn vé phía trình duyệt, không gọi API giữ chỗ. Trạng thái vẫn là 226 AVAILABLE / 1 BLOCKED / 53 SOLD, 0 hold ACTIVE. |
