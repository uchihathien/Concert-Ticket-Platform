# Hoàn tiền & giải quyết tiền treo

Epic gộp ba hạng mục: **giải quyết tiền treo** (khoản tiền vào mà không khớp đơn nào / khớp đơn đã đóng),
**khách yêu cầu hoàn tiền**, và **admin hoàn chủ động / duyệt yêu cầu**. Mọi giao tiếp giữa các service đi qua
Outbox; không có lời gọi đồng bộ nào làm thay đổi tiền ngoài bước "hỏi trước" và "giành lại ghế" (mô tả bên dưới).

## Nguyên tắc

1. Không `UPDATE` trực tiếp trạng thái bằng SQL trên production. Mọi chuyển trạng thái đi qua use case, bằng
   `UPDATE … WHERE id = ? AND status = ?` — gọi lặp hay hai admin bấm cùng lúc thì đúng một bên đổi được.
2. Mọi lệnh ghi có `Idempotency-Key` (khách và admin) hoặc khoá tự nhiên (`refund:<requestId>`,
   `suspense-refund:<unmatchedId>`, `refund-transfer:<transferId>`): gọi lặp không sinh bút toán kép, không nhả
   ghế hai lần, không gửi thư hai lần.
3. **Không hoàn tự động nếu có vé `CHECKED_IN`** — chặn rõ ràng (`REFUND_BLOCKED_CHECKED_IN`), ở mọi đường hoàn
   đơn PAID. Người đã vào cửa thì hoàn là quyết định của con người, ngoài hệ thống.
4. Quy tắc hoàn **một nguồn duy nhất**: `com.nexaticket.kernel.refund.RefundPolicy` (shared-kernel). ai-chatbox
   dùng nó để trả lời khách; ordering hỏi ai-chatbox (`GET /internal/refund-policies/{eventId}`) để áp đúng quy
   tắc đó khi duyệt. Không hỏi được → **503 `REFUND_CHECK_UNAVAILABLE`** (đóng cửa, không đoán).
5. Tiền thật vẫn chuyển **ngoài hệ thống** (payOS không có API hoàn tiền): payment-service ghi lệnh
   `refund_transfers` ở `PENDING_TRANSFER`, admin chuyển khoản rồi bấm xác nhận kèm mã giao dịch ngân hàng.

## Các luồng

### A. Tiền treo (`unmatched_payments`)

`PENDING → RESOLVED_PAID | RESOLVED_REFUNDED | REJECTED`. Admin chọn một trong ba quyết định:

| Quyết định | Điều kiện | Hệ quả |
| --- | --- | --- |
| `CONFIRM_PAID` | Đơn ở `MANUAL_REVIEW`/`EXPIRED`/`CANCELLED`, **số tiền khớp đúng tổng đơn**, giành lại được **mọi** ghế | Đơn → `PAID` (`order.paid` kèm `unmatchedPaymentId`) → phát vé; sổ cái ghi Nợ 2030 (không Nợ 1010 lần hai) |
| `REFUND` | — | Đơn `MANUAL_REVIEW` → `REFUNDED` (`order.review-refunded`: nhả ghế, không thu hồi vé, không đảo N1); sổ cái 2030 → 2020; tạo lệnh chuyển khoản hoàn |
| `REJECT` | **Bắt buộc ghi chú** | Chỉ đóng hồ sơ + audit. Tiền **vẫn nằm ở 2030** (xem rủi ro) |

Cơ chế an toàn: payment-service **claim** quyết định (`resolving_decision`) trước khi gọi ordering; ordering từ
chối thì nhả claim; không liên lạc được thì **giữ claim** (admin gọi lại cùng quyết định để hoàn tất, quyết định
khác bị `UNMATCHED_DECISION_CONFLICT`).

### B. Khách yêu cầu hoàn (`refund_requests`)

`REQUESTED → APPROVED | REJECTED`. Khách `POST /v1/orders/{id}/refund-requests` (header `Idempotency-Key`).
Điều kiện: đơn của chính khách, `PAID`, 0 yêu cầu đang mở, `RefundPolicy` cho phép (và **trước giờ diễn**), không
có vé đã check-in. Policy chưa khai báo cho sự kiện → vẫn mở yêu cầu, để admin xem. Khách xem tiến độ và lý do
từ chối bằng `GET /v1/orders/{id}/refund-requests`.

### C. Admin hoàn / duyệt

Một transaction duy nhất: `refund_requests REQUESTED→APPROVED` + `orders PAID→REFUNDED` + outbox `order.refunded`.

Người nhận `order.refunded` (mỗi bên một queue riêng, để bên chậm không chặn bên khác):

| Consumer | Việc làm | Idempotent nhờ |
| --- | --- | --- |
| ticketing | thu hồi vé `VALID → REVOKED` (vé `CHECKED_IN` giữ nguyên) | `WHERE status='VALID'` |
| inventory | ghế `SOLD/RESERVED → AVAILABLE`, đặt chỗ → `REFUNDED` | `WHERE status IN (SETTLED, RESERVED)` |
| payment | ghi `refund_transfers` `PENDING_TRANSFER` | `UNIQUE(source_type, source_id)` |
| ledger | đảo N1: Nợ 2011 + Nợ 4010 / Có 2020 | khoá bút toán `refund:<requestId>` |
| notification | thư "đã hoàn tiền" | `eventId` |
| analytics | trừ doanh thu (đã có sẵn) | — |

Admin xác nhận đã chuyển khoản → `refund_transfers PENDING_TRANSFER → REFUNDED` → `payment.refund-transferred`
→ ledger Nợ 2020 / Có 1010.

## API

Khách (qua gateway, JWT):

| Method | Path | Việc |
| --- | --- | --- |
| POST | `/v1/orders/{orderId}/refund-requests` | Gửi yêu cầu hoàn; header `Idempotency-Key` bắt buộc |
| GET | `/v1/orders/{orderId}/refund-requests` | Xem tiến độ, lý do từ chối |

Quản trị (`SUPER_ADMIN`, gateway route `ordering-platform` / `payment-platform`):

| Method | Path | Việc |
| --- | --- | --- |
| POST | `/v1/platform/orders/{id}/refund` | Hoàn chủ động `{reason}` + `Idempotency-Key` |
| GET | `/v1/platform/refund-requests?status=` | Hàng đợi yêu cầu |
| POST | `/v1/platform/refund-requests/{id}/approve` | Duyệt |
| POST | `/v1/platform/refund-requests/{id}/reject` | Từ chối, `{note}` bắt buộc |
| GET | `/v1/platform/payments/unmatched?status=` | Danh sách tiền treo |
| POST | `/v1/platform/payments/unmatched/{id}/resolve` | `{decision: CONFIRM_PAID \| REFUND \| REJECT, note}` |
| GET | `/v1/platform/refund-transfers` | Lệnh chuyển khoản hoàn |
| POST | `/v1/platform/refund-transfers/{id}/complete` | `{bankReference}` |

Nội bộ (`X-Internal-Token`, không route qua gateway): `POST /internal/orders/{id}/confirm-resolved`,
`POST /internal/orders/{id}/refund-resolved`, `POST /internal/reservations/{orderId}/reclaim`,
`GET /internal/tickets/orders/{orderId}/summary`, `GET /internal/refund-policies/{eventId}`.

## Rủi ro còn lại (đã chấp nhận, có chủ đích)

- **Đua check-in**: kiểm "không có vé CHECKED_IN" và hoàn không cùng transaction (khác service). Khách quét vé đúng
  khoảng giữa hai bước sẽ vừa vào cửa vừa được hoàn; vé đó giữ `CHECKED_IN` và hiện ở báo cáo vào cửa.
- **Phụ thuộc ai-chatbox** để lấy policy: nó chết thì không duyệt được (503), nhưng không bao giờ duyệt sai.
- **`CONFIRM_PAID` với tiền thiếu/thừa** bị từ chối — chỉ còn đường hoàn. Ghế bị bán cho người khác cũng vậy.
- **`REJECT` để lại số dư ở 2030**: đó là tiền thật chưa có chủ; số dư tồn đọng ở 2030 là tín hiệu cho người đối soát.
- **Thứ tự giữa các queue ledger không đảm bảo**: 2030/2020 có thể tạm lệch vài giây rồi tự cân.
- **Nợ 2011 có thể âm** nếu phần tổ chức đã rời "đang giữ"; đó là khoản tổ chức nợ nền tảng, hiện trên số dư tổ chức.
- **Hoàn tiền thật thủ công** vì payOS không có API hoàn; `RefundPayoutGateway` là điểm cắm khi có.

Chi tiết vận hành: [runbooks/payment-reconciliation.md](runbooks/payment-reconciliation.md).
