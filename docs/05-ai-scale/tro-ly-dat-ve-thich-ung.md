# Trợ lý đặt vé thích ứng — báo cáo rà soát và tối ưu

Phạm vi: luồng đặt vé trong khung chat (`ai-chatbox-service`, `ChatBookingFlow`) và thẻ đề xuất ở web/app.
Ngày: 22/12/2026. Nhánh: `feat/tro-ly-dat-ve-thich-ung` (backend và frontend).

## 1. Hiện trạng và nguyên nhân luồng cứng

Luồng đặt vé trong chat là bộ điều phối bằng code (không qua mô hình) vì mô hình 7B chạy cục bộ mất 30 giây tới
2 phút mỗi lượt và hay sai đúng các bước tra cứu. Thiết kế đó đúng; cái sai nằm ở **độ hẹp của cách hiểu câu**:

| # | Nguyên nhân | Hệ quả khách thấy |
|---|---|---|
| 1 | Chỉ nhận câu theo mẫu "đặt/mua N vé …"; phần còn lại của câu cả vào ô tên sự kiện | "mua 2 vé VIP Bản Tâm ngày 9/1" bị tìm như tên sự kiện "VIP Bản Tâm ngày 9/1" → không thấy |
| 2 | Bản nháp chỉ nhớ 4 thứ (sự kiện, suất, khu, số vé); hạng, ngày, giờ, ngân sách không có chỗ lưu | Khách đã nói "VIP", "ngày 9/1" mà bước sau hỏi lại |
| 3 | Gõ tay chỉ nhận số vé và tên hạng **khớp tuyệt đối**; mọi câu khác rơi sang mô hình | "thôi lấy 4 vé", "loại rẻ hơn", "suất sớm hơn" mất 20–35 giây và trả lời lạc đề |
| 4 | Không có đường sửa lựa chọn khi đã có đề xuất (chỉ nút "Đổi lựa chọn" quay về hỏi hạng) | Đổi số vé phải làm lại từ đầu |
| 5 | Chip hạng vé liệt kê **từng khu** | Sự kiện thật có 34 khu nhưng chỉ 5 hạng → 34 nút trùng tên |
| 6 | Tìm sự kiện tin tuyệt đối vào tìm kiếm của catalog (khớp từng từ, lỏng) | "VIP Bản Tâm" chọn nhầm "Chillpark **Tam** Đảo" (lỗi thật, quan sát trên dữ liệu dev) |
| 7 | Mô hình không biết khách đang đặt dở gì khi trả lời câu hỏi xen ngang | Trả lời xong thì mất mạch, không có đường quay lại |
| 8 | Thiếu vé: lập đề xuất bị từ chối rồi hỏi lại hạng từ đầu | Không có phương án thay thế |

## 2. Thay đổi

**Hiểu câu (`BookingUtterance`, mới).** Rút từ MỘT câu: số vé ("hai vé", "cho mình và một người bạn", "nhóm mình
có 4 người", "một mình", cộng/trừ "thêm 1 vé nữa"), ngày (9/1, 9 tháng 1, thứ bảy, cuối tuần), giờ (19h30, 7 giờ
tối), trần giá (dưới 1 triệu, 500k, tầm 2tr), "rẻ nhất/đắt nhất/rẻ hơn/đắt hơn", "suất đầu/cuối/sớm hơn/muộn
hơn", "vé đó". Chạy được cả khi gõ không dấu (bản gập dấu cùng độ dài nên cắt được phần đã hiểu khỏi tên sự
kiện). Không dùng mô hình để trích: lý do như trên, và nó kiểm thử được từng cách nói (49 ca).

**Nhớ ngữ cảnh.** `BookingDraft.Prefs` (migration V0112, cột `prefs JSONB`): hạng, ngày, giờ, trần giá, thứ tự giá.
Là *gợi ý để lọc*, không phải lựa chọn — giá trị thật (slug, suất, khu) vẫn nằm ở cột cũ và luôn được kiểm với
catalog. Đổi suất thì bỏ ngày/giờ đã được trả lời; chọn khu thì bỏ hạng/giá.

**Bộ điều phối (`ChatBookingFlow`).** Chỉ hỏi khi thiếu: một suất → chọn luôn; nhiều suất → chỉ hiện suất khớp
ngày/giờ và còn vé; một hạng (hoặc một hạng khớp "VIP"/trần giá) → chọn luôn, nói rõ tên và giá; đã có số vé →
không hỏi lại. Chọn theo **hạng** (nhóm khu cùng tên và giá); khu cụ thể do code chọn, ưu tiên khu còn đủ chỗ.
Thiếu vé → đưa ba cách đi tiếp (lấy số còn lại / hạng khác còn đủ / suất khác còn đủ). Hạng khách muốn đã hết →
gợi ý suất khác còn hạng đó và các hạng còn vé. Sự kiện không có hạng khách nhắc ("VIP") → nói thật. Dò sự kiện
theo thứ tự chắc → lỏng (tên đủ từ trên danh sách đang bán → cụm tên + tên hạng → tìm kiếm catalog → so mờ).

**Sửa giữa chừng.** "đổi thành 3 vé", "thêm 1 vé nữa", "loại rẻ hơn", "đổi sang Hồng Tâm", "suất sớm hơn" chỉ đổi đúng
ô được nhắc; đề xuất đang mở bị huỷ rồi lập lại (đề xuất không giữ chỗ). Không đổi được gì thì giữ nguyên đề xuất.
"Thôi không đặt nữa" xoá bản nháp và huỷ đề xuất.

**Hỏi xen ngang.** Agent gắn dòng trạng thái đặt vé vào lượt hỏi mô hình và, sau câu trả lời, gắn lại chip của bước đang
chờ để quay lại bằng một cú bấm. "Còn bao lâu?" khi chưa có đề xuất/đơn được trả lời bằng code (chưa giữ chỗ nào),
thay vì để mô hình tự bịa số phút.

**Hết hạn/lỗi.** Đơn hết hạn hoặc huỷ → chip "Đặt lại như cũ"; nút "Đặt lại vé <tên>" trên thẻ thanh toán và nút "Đặt
lại" trên đề xuất hết hạn (web + app) dựng lại đúng sự kiện, suất, hạng, số vé. Đơn còn sống thì "đặt lại" **không**
lập đề xuất mới (tránh đơn trùng).

**Tóm tắt đơn.** Sự kiện, suất, nơi diễn, hạng, số vé, đơn giá × số lượng = tổng, khu, hạn đề xuất 10 phút; lời
hướng dẫn sửa chỉ ở lần đầu.

## 3. Đảm bảo nghiệp vụ (không đổi, được giữ)

- Mô hình **không** quyết tính hợp lệ: số vé 1–6, suất thuộc sự kiện, khu thuộc suất, tồn kho đều do code kiểm
  (`BookingProposalUseCase`) với dữ liệu từ catalog/inventory.
- Số chỗ đọc lại từ inventory ở **mỗi lượt** cần nó, không cache giữa các lượt.
- Luồng chỉ lập đề xuất; giữ chỗ và tạo đơn chỉ khi bấm Đồng ý (ADR-2001); khoá chống trùng suy từ id đề xuất, nên
  gửi lại cùng yêu cầu thay đề xuất cũ cùng khu chứ không tạo đơn thứ hai.
- Cần đăng nhập: endpoint lấy `userId` từ JWT; giao diện mời đăng nhập thay vì cho gõ.

## 4. Kiểm thử

- Backend: 816 test đơn vị (trước 772) — mới: `BookingUtteranceTest` (49), `ChatBookingFlowAdaptiveTest` (41),
  `BookingFlowEfficiencyTest`, 2 ca agent; Testcontainers/Postgres thật cho migration V0112 và lưu `prefs`.
- Frontend web-customer: 214 test; mới: đề xuất hết hạn có nút "Đặt lại", gợi ý sửa bằng lời, chưa đăng nhập.
- Chạy thật với dữ liệu catalog/inventory dev (dịch vụ mới ở cổng riêng, Postgres thật, tài khoản khách dev).

### Trước/sau trên cùng 10 kịch bản (`BookingFlowEfficiencyTest`, khách bấm chip đầu tiên)

| Chỉ số | Trước | Sau |
|---|---|---|
| Kịch bản tới được thẻ đề xuất trong ≤ 6 lượt | 3/10 | **10/10** |
| Tổng lượt khách (các kịch bản hoàn thành) | 8 (3 kịch bản) | 15 (10 kịch bản) |
| Câu hỏi của trợ lý (các kịch bản hoàn thành) | 5 | 3 |
| Câu đủ ý "2 vé VIP Bản Tâm ngày 9/1" | không hoàn thành | 1 lượt |
| Hai suất, khách nói "20h" | 3 lượt | 1 lượt |
| Đổi số vé / loại rẻ hơn sau khi có đề xuất | không được | 2 lượt |

### Dữ liệu thật (dev)

| Lượt | Trước (dịch vụ cũ) | Sau |
|---|---|---|
| "Tôi muốn mua 2 vé VIP Bản Tâm ngày 9/1" | 0,5 s, **chọn nhầm** "Chillpark Tam Đảo" | 0,3 s, đúng sự kiện; nói rõ "không có hạng VIP", hiện 5 hạng (trước: 34 khu) |
| "Hợp Tâm" | 34 s, "chưa tra được sự kiện" | 0,13 s, thẻ đề xuất kèm tóm tắt đơn |
| "đổi thành 3 vé" | 27 s, lạc sang chính sách chuyển nhượng | 0,07 s, đề xuất mới 3 vé |
| "loại rẻ hơn" | không hỗ trợ | 0,07 s |
| "đề xuất này còn bao lâu?" | qua mô hình (19 s, có thể bịa) | 0,01 s, "còn khoảng 10 phút (tới …)" |

Thời gian là số đo một lần trên máy dev (catalog/inventory thật, Ollama cục bộ cho các lượt qua mô hình).

## 5. Giới hạn đã biết

- **Chưa chọn từng ghế trong chat.** Sản phẩm đặt theo khu và số lượng, ghế do hệ thống xếp; chat không đề xuất "ghế
  liền nhau" vì backend không đảm bảo điều đó. Thẻ đề xuất chỉ dẫn tới sơ đồ trên trang sự kiện khi hạng có nhiều khu.
- Event Card / Ticket Card / Seat Map riêng chưa có; thay bằng chip có giá, số chỗ và tóm tắt đơn trong thẻ đề xuất.
- WebSocket/Redis: luồng chat không giữ chỗ trước khi Đồng ý nên không cần; tồn kho được đọc lại mỗi lượt.
- Câu ngoài các mẫu đã hiểu vẫn rơi sang mô hình (cố ý); mô hình 7B cục bộ có thể trả lời kém ở các câu đó
  (ví dụ mô tả vị trí khu) — chip quay lại đặt vé vẫn được gắn.
- Cần chạy migration V0112 (tự chạy khi dịch vụ khởi động; cột mới có mặc định nên bản cũ vẫn chạy được).
