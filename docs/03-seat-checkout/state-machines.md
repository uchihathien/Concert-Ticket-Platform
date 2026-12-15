# Seat, hold, order, payment state machines

## session_seats.status

```text
AVAILABLE --hold--> HELD
HELD --release/expire--> AVAILABLE
HELD --create order--> RESERVED
RESERVED --paid--> SOLD
RESERVED --order expire/cancel--> AVAILABLE
SOLD --refund (order.refunded)--> AVAILABLE   (seat_reservations → REFUNDED; idempotent, xem refunds.md)
SOLD --terminal if checked-in--> (stay SOLD; ticket CANCELLED/REFUNDED separately)
* --admin--> BLOCKED
BLOCKED --admin--> AVAILABLE
```

## seat_holds.status

```text
ACTIVE --> RELEASED | EXPIRED | CONVERTED
```

## orders.status

```text
AWAITING_PAYMENT --> PAID
AWAITING_PAYMENT --> EXPIRED
AWAITING_PAYMENT --> CANCELLED
EXPIRED | CANCELLED --> MANUAL_REVIEW   (tiền vào sau khi đơn đã đóng)
PAID --> REFUNDED
MANUAL_REVIEW --> REFUNDED | CANCELLED  (xử lý tay; KHÔNG quay lại PAID)
```

`MANUAL_REVIEW` vào từ đơn **đã đóng**, không từ `AWAITING_PAYMENT`: khách chuyển khoản ở phút chót
và webhook tới sau khi `ExpireOrdersJob` (15 giây một nhịp) vừa đóng đơn và nhả ghế.

`MANUAL_REVIEW|EXPIRED|CANCELLED → PAID` **chỉ** đi qua quyết định `CONFIRM_PAID` của admin trên một khoản tiền
treo (`ResolveSuspenseHandler`), với hai điều kiện cứng: số tiền khớp đúng tổng đơn, và Inventory giành lại được
**mọi** ghế (all-or-nothing). Ghế đã nhả lúc đóng đơn và có thể đã bán cho người khác — thiếu dù một ghế thì
Inventory trả 409 và đơn đi đường hoàn tiền thay vì phát vé cho chỗ đã có chủ. `PAID` cũng không bao giờ về
`AWAITING_PAYMENT`. Chi tiết: [refunds.md](../04-operations/refunds.md).

`PAID → REFUNDED` và `MANUAL_REVIEW → REFUNDED` chỉ đi qua `RefundTransactions` (`UPDATE … WHERE status = ?`).
`PAID → REFUNDED` bị chặn khi còn vé `CHECKED_IN`.

## refund_requests.status (ordering)

```text
REQUESTED --> APPROVED | REJECTED     (UPDATE … WHERE status = 'REQUESTED': hai admin cùng bấm thì một bên thua)
```

Tối đa một yêu cầu `REQUESTED`/`APPROVED` mỗi đơn (unique index một phần). `REJECTED` bắt buộc có `admin_note`.

## unmatched_payments.status (payment)

```text
PENDING --> RESOLVED_PAID      (CONFIRM_PAID: đơn → PAID)
PENDING --> RESOLVED_REFUNDED  (REFUND: tạo lệnh chuyển khoản hoàn)
PENDING --> REJECTED           (REJECT: bắt buộc ghi chú; tiền vẫn ở TK 2030)
```

`resolving_decision` là claim tạm trong lúc payment đang gọi ordering; không phải trạng thái.

## refund_transfers.status (payment)

```text
PENDING_TRANSFER --> REFUNDED  (admin xác nhận đã chuyển khoản, kèm bank_reference)
```

`UNIQUE(source_type, source_id)` bảo đảm mỗi yêu cầu hoàn / mỗi khoản tiền treo chỉ có một lệnh chuyển khoản.

Đường vào nằm ở `ConfirmPaymentHandler`: payment-service gọi `POST /internal/orders/{id}/confirm-payment`,
nhận về `{"outcome":"MANUAL_REVIEW"}` và **200** — không phải 500. Trả lỗi ở đó khiến payOS giao lại
mãi, và transaction rollback bên payment sẽ xoá luôn dòng `bank_webhook_log` của một khoản tiền có
thật.

## payment_intents.status

Tên bảng thật là `payment_intents` (ADR-0016); `payment_attempts` là tên cũ thời SePay.

```text
PENDING --> CONFIRMED           (webhook/đối soát/sandbox, số tiền đủ)
PENDING --> CANCELLED           (đơn đóng: Ordering gọi DELETE /internal/payment-intents/{orderId})
PENDING --> EXPIRED             (ExpireIntentsJob, lưới dọn khi lời gọi trên thất lạc)
```

`CONFIRMED` là trạng thái cuối của intent. Kết quả **đối chiếu** một lần báo có — `DUPLICATE`,
`AMOUNT_MISMATCH`, `NOT_PENDING`, `UNKNOWN_REFERENCE`, `REJECTED` — không phải trạng thái của
intent; chúng nằm ở cột `outcome` của `bank_webhook_log`.

## tickets.status

```text
VALID --> CHECKED_IN
VALID --> REVOKED   (order.refunded; trong mã là REVOKED + revoke_reason='REFUNDED', không có trạng thái REFUNDED riêng)
CHECKED_IN --> (no reopen MVP; không bao giờ bị thu hồi, và chặn hoàn tự động cả đơn)
```

## Worker responsibilities

| Worker | Trigger | Action |
| --- | --- | --- |
| Hold expiry | `seat_holds.expires_at` + Redis TTL | ACTIVE→EXPIRED; seats AVAILABLE; WS |
| Payment expiry | `orders.payment_expires_at` | AWAITING→EXPIRED; đóng link payOS; seats AVAILABLE; WS |
| Intent expiry | `payment_intents.expires_at` | PENDING→EXPIRED (lưới dọn, không gọi payOS) |
| Outbox publisher | new outbox rows | publish RabbitMQ |

## Consumer của sự kiện đơn hàng

Bốn consumer độc lập trên cùng `order.paid`, và một trên đường đóng đơn. Mỗi cái idempotent và
không phụ thuộc thứ tự (ADR-1009).

| Queue | Sự kiện | Việc |
| --- | --- | --- |
| `inventory.ordering.paid` | `order.paid` | RESERVED → SOLD |
| `ticketing.ordering.paid` | `order.paid` | phát vé |
| `ledger.ordering.paid` | `order.paid` | bút toán N1 (tuần tự) |
| `ledger.payment.unmatched` | `payment.unmatched` (exchange `nexaticket.payment`) | treo tiền vào mà không thành vé vào TK 2030 (tuần tự) |
| `notification.ordering.paid` | `order.paid` | email "đã thanh toán" |
| `inventory.ordering.closed` | `order.expired`, `order.cancelled` | nhả ghế về AVAILABLE |
| `notification.ordering.expired` | `order.expired` | email "đơn hết hạn" |
| `analytics.ordering.all` | `#` | read model doanh thu |

Lời gọi HTTP thẳng từ Ordering sang Inventory và Payment lúc đóng đơn là đường **nhanh**, không
phải đường chắc chắn: nó "cố gắng hết sức" và hỏng thì thôi. Đường chắc chắn là các queue trên.
