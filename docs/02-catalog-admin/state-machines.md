# Catalog state machines

## Event status

```text
DRAFT --> PUBLISHED : publish (materialize session_seats)
PUBLISHED --> UNPUBLISHED : unpublish
UNPUBLISHED --> PUBLISHED : re-publish (no rematerialize sold seats; only fill new if policy allows — MVP: rematerialize only seats not existing)
PUBLISHED --> CANCELLED : cancel (ops; refunds out of band)
DRAFT --> CANCELLED : abandon
```

### Rút xuống và huỷ đều dừng bán

`unpublish` và `cancel` (từ `PUBLISHED`/`UNPUBLISHED`) không chỉ đổi trạng thái ở Catalog. Hai chốt
chặn người mua mới, một đồng bộ và một bất đồng bộ:

| Chốt | Ở đâu | Có hiệu lực |
| --- | --- | --- |
| Báo giá từ chối `409 EVENT_NOT_ON_SALE` | `GET /internal/sessions/{id}/pricing` — bước 3 của saga checkout | Ngay khi transaction rút/huỷ commit. Ordering bù trừ (nhả chỗ), **không ghi đơn**. |
| `session.sales_halted` (mỗi suất một message, qua outbox) | Inventory ghi mốc dừng vào `session_sales_gate`; giữ chỗ mới nhận `409 SALES_CLOSED` | Sau độ trễ của hàng đợi. |

Dừng bán **không đụng tới chỗ nào**: ghế đã bán, giữ chỗ đang sống và đặt chỗ đang chờ thanh toán
giữ nguyên. Publish lại (`UNPUBLISHED --> PUBLISHED`) mở bán lại: `session.published` mang
`publishedAt`, và Inventory coi suất là đang dừng khi và chỉ khi mốc dừng không cũ hơn mốc publish —
nên kết quả không phụ thuộc thứ tự hai message tới nơi.

Chưa nằm trong phạm vi này: đơn đã ở `AWAITING_PAYMENT` trước lúc huỷ vẫn nhận được tiền, và vé đã
bán của sự kiện bị huỷ chưa được hoàn tự động.

## Seat map status

```text
DRAFT --> ACTIVE : activate
ACTIVE --> ARCHIVED : when another map activated or venue archived
```

## Session seat lifecycle (sau materialize)

Owned transitions chi tiết ở milestone 03:

```text
AVAILABLE --> HELD --> AVAILABLE     (release/expire hold)
AVAILABLE --> HELD --> RESERVED --> SOLD
RESERVED --> AVAILABLE               (order expire / cancel)
SOLD --> (terminal for inventory; refund may BLOCKED/AVAILABLE per policy)
BLOCKED = admin holdout
```

## Promotion

`active=true` trong `[starts_at, ends_at]` và dưới `max_redemptions`; Orders enforce atomically.
