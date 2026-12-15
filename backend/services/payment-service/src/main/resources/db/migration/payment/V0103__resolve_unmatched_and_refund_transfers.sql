-- payment-service: giải quyết tiền treo (unmatched_payments) và ghi nhận lệnh chuyển khoản hoàn tiền.
--
-- Trước V0103 một khoản tiền treo chỉ có hai trạng thái (OPEN / RESOLVED) và KHÔNG có writer nào chuyển nó sang
-- RESOLVED: nó nằm ở tài khoản treo 2030 mãi mãi. Giờ admin chọn một trong ba quyết định:
--   CONFIRM_PAID : tiền đúng là của đơn → đơn thành PAID (RESOLVED_PAID)
--   REFUND       : trả lại cho khách → lệnh chuyển khoản hoàn (RESOLVED_REFUNDED)
--   REJECT       : đóng mà không hạch toán, bắt buộc có ghi chú (REJECTED)

-- ---------------------------------------------------------------------------
-- Trạng thái mới.
--
--   PENDING           : chưa ai giải quyết (tên cũ: OPEN)
--   RESOLVED_PAID     : đã xác nhận là tiền của đơn
--   RESOLVED_REFUNDED : đã quyết định hoàn cho khách
--   REJECTED          : đã đóng, không hạch toán
-- ---------------------------------------------------------------------------
ALTER TABLE unmatched_payments DROP CONSTRAINT ck_unmatched_status;
ALTER TABLE unmatched_payments DROP CONSTRAINT ck_unmatched_resolved;
DROP INDEX idx_unmatched_open;
DROP INDEX idx_unmatched_unflagged;

UPDATE unmatched_payments SET status = 'PENDING' WHERE status = 'OPEN';
-- Chưa từng có writer nào ghi RESOLVED; nếu ai đó sửa tay thì khoản đó đã bị đóng mà không có quyết định rõ.
UPDATE unmatched_payments SET status = 'REJECTED',
       resolution_note = COALESCE(resolution_note, 'Đóng thủ công trước khi có luồng giải quyết (V0103)')
 WHERE status = 'RESOLVED';

ALTER TABLE unmatched_payments ALTER COLUMN status SET DEFAULT 'PENDING';
ALTER TABLE unmatched_payments ADD CONSTRAINT ck_unmatched_status CHECK (
    status IN ('PENDING', 'RESOLVED_PAID', 'RESOLVED_REFUNDED', 'REJECTED'));
ALTER TABLE unmatched_payments ADD CONSTRAINT ck_unmatched_resolved CHECK (
    (status = 'PENDING') = (resolved_at IS NULL));

-- Ai quyết. Giữ cả khi hồ sơ giải quyết bị chỉnh sau này.
ALTER TABLE unmatched_payments ADD COLUMN resolved_by UUID;

-- Chốt quyết định (claim). Hai admin cùng mở một khoản và bấm hai quyết định KHÁC nhau (một người xác nhận
-- đã thu, một người hoàn) không được cùng thắng: cái nào claim được trước thì giữ, cái kia nhận 409.
-- Claim cũng là dấu "đang xử lý" khi gọi Ordering giữa chừng bị lỗi mạng — gọi lại CÙNG quyết định thì làm
-- nốt, gọi quyết định khác thì bị chặn cho tới khi xong hoặc bị Ordering từ chối dứt khoát (lúc đó nhả claim).
ALTER TABLE unmatched_payments ADD COLUMN resolving_decision TEXT;
ALTER TABLE unmatched_payments ADD CONSTRAINT ck_unmatched_decision CHECK (
    resolving_decision IS NULL OR resolving_decision IN ('CONFIRM_PAID', 'REFUND', 'REJECT'));

-- Đóng khoản treo mà không nói lý do là cách tiền biến mất khỏi tầm nhìn.
ALTER TABLE unmatched_payments ADD CONSTRAINT ck_unmatched_rejected_has_note CHECK (
    status <> 'REJECTED' OR (resolution_note IS NOT NULL AND length(btrim(resolution_note)) > 0));

-- Khoản đã giải quyết thì phải biết ai quyết và quyết gì. NOT VALID: dòng cũ (nếu có) không làm migration dừng.
ALTER TABLE unmatched_payments ADD CONSTRAINT ck_unmatched_resolution_complete CHECK (
    status = 'PENDING' OR (resolved_by IS NOT NULL AND resolving_decision IS NOT NULL))
    NOT VALID;

CREATE INDEX idx_unmatched_pending ON unmatched_payments (detected_at) WHERE status = 'PENDING';
CREATE INDEX idx_unmatched_unflagged ON unmatched_payments (detected_at)
    WHERE status = 'PENDING' AND order_id IS NOT NULL AND NOT order_flagged;

-- ---------------------------------------------------------------------------
-- Lệnh chuyển khoản hoàn tiền cho khách.
--
-- payOS không có API hoàn tiền / chi hộ trong cấu hình hiện tại, nên việc trả tiền là CHUYỂN KHOẢN TAY: mỗi
-- lệnh nằm PENDING_TRANSFER cho tới khi admin xác nhận đã chuyển (kèm mã giao dịch ngân hàng) → REFUNDED.
-- Cổng RefundPayoutGateway tách riêng: khi có provider hoàn tiền thật, adapter đổi mà bảng này không đổi.
--
--   ORDER_REFUND    : hoàn đơn đã PAID (source_id = refund_requests.id của ordering)
--   SUSPENSE_REFUND : hoàn một khoản tiền treo (source_id = unmatched_payments.id)
--
-- UNIQUE (source_type, source_id) là chốt idempotency: sự kiện order.refunded giao lại, hay admin bấm "hoàn"
-- hai lần trên một khoản treo, đều chỉ tạo được MỘT lệnh chuyển khoản.
-- ---------------------------------------------------------------------------
CREATE TABLE refund_transfers (
    id             UUID        PRIMARY KEY,
    source_type    TEXT        NOT NULL,
    source_id      UUID        NOT NULL,
    order_id       UUID,
    amount_vnd     BIGINT      NOT NULL,
    provider       TEXT        NOT NULL DEFAULT 'MANUAL',
    status         TEXT        NOT NULL DEFAULT 'PENDING_TRANSFER',
    bank_reference TEXT,
    created_at     TIMESTAMPTZ NOT NULL DEFAULT now(),
    completed_at   TIMESTAMPTZ,
    completed_by   UUID,

    CONSTRAINT uq_refund_transfer_source UNIQUE (source_type, source_id),
    CONSTRAINT ck_refund_transfer_source_type CHECK (source_type IN ('ORDER_REFUND', 'SUSPENSE_REFUND')),
    CONSTRAINT ck_refund_transfer_amount CHECK (amount_vnd > 0),
    CONSTRAINT ck_refund_transfer_status CHECK (status IN ('PENDING_TRANSFER', 'REFUNDED')),
    CONSTRAINT ck_refund_transfer_completed CHECK ((status = 'REFUNDED') = (completed_at IS NOT NULL))
);

CREATE INDEX idx_refund_transfer_pending ON refund_transfers (created_at) WHERE status = 'PENDING_TRANSFER';
