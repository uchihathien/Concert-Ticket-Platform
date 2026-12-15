-- ordering-service: yêu cầu hoàn tiền, và các cột đơn cần để hoàn tiền / giải quyết tiền treo.
--
-- Trước migration này trạng thái REFUNDED có trong enum nhưng KHÔNG có code nào ghi nó. Hơn nữa nó còn
-- bất khả thi: ck_paid_has_timestamp buộc `paid_at IS NOT NULL` khi và chỉ khi status = 'PAID', nên một đơn
-- PAID chuyển sang REFUNDED (vẫn mang paid_at — mốc đó đã đi vào sổ cái) sẽ bị database từ chối.

-- ---------------------------------------------------------------------------
-- Ràng buộc paid_at: tách thành hai chiều, để REFUNDED giữ được mốc đã trả tiền.
--
--   * PAID luôn có paid_at.
--   * Trạng thái CHƯA TỪNG được công nhận là đã trả tiền (đang chờ, hết hạn, huỷ, chờ đối soát) thì
--     không bao giờ có paid_at — cùng lý do với flagManualReview: mốc đó đi vào sổ cái.
--   * REFUNDED có thể có (đơn PAID đã hoàn) hoặc không (đơn MANUAL_REVIEW được hoàn trực tiếp).
-- ---------------------------------------------------------------------------
ALTER TABLE orders DROP CONSTRAINT ck_paid_has_timestamp;
ALTER TABLE orders ADD CONSTRAINT ck_paid_has_timestamp CHECK (status <> 'PAID' OR paid_at IS NOT NULL);
ALTER TABLE orders ADD CONSTRAINT ck_unpaid_has_no_paid_at CHECK (
    status NOT IN ('AWAITING_PAYMENT', 'EXPIRED', 'CANCELLED', 'MANUAL_REVIEW') OR paid_at IS NULL);

-- ---------------------------------------------------------------------------
-- Cột trên orders.
--
--   refunded_at / refund_reason : lúc và lý do đơn sang REFUNDED.
--   resolved_unmatched_id       : khoản tiền treo (payment-service.unmatched_payments) đã được admin chọn
--       "xác nhận đã thu" để đưa đơn này từ MANUAL_REVIEW sang PAID. Có giá trị này nghĩa là tiền của đơn
--       đang nằm ở tài khoản treo 2030 chứ không phải 1010, và sổ cái phải ghi nợ 2030 khi nhận order.paid.
--       Cũng là khoá idempotency của lần giải quyết đó: gọi lại với cùng id trả "đã xong", khác id thì 409.
--
-- NOT VALID: chỉ ràng các lần ghi MỚI. Đơn REFUNDED có sẵn (nếu có người từng sửa tay) không làm migration
-- dừng; chúng không có writer nào trong code nên không thể sinh thêm.
-- ---------------------------------------------------------------------------
ALTER TABLE orders ADD COLUMN refunded_at           TIMESTAMPTZ;
ALTER TABLE orders ADD COLUMN refund_reason         TEXT;
ALTER TABLE orders ADD COLUMN resolved_unmatched_id UUID;
ALTER TABLE orders ADD CONSTRAINT ck_refunded_has_timestamp
    CHECK (status <> 'REFUNDED' OR refunded_at IS NOT NULL) NOT VALID;

-- ---------------------------------------------------------------------------
-- Yêu cầu hoàn tiền.
--
-- Một dòng là một lần "xin hoàn" của khách (source = USER) hoặc một lần admin chủ động hoàn (ADMIN). Admin
-- chủ động cũng đi qua bảng này — một dòng duy nhất để nhìn mọi khoản hoàn của một đơn, ai quyết, lúc nào.
--
--   REQUESTED : đang chờ admin. Khách thấy "đang xử lý".
--   APPROVED  : đã duyệt; đơn đã sang REFUNDED CÙNG transaction với dòng này (xem RefundTransactions).
--   REJECTED  : từ chối, bắt buộc có admin_note — khách đọc lý do này.
--
-- refund_amount_vnd chốt theo total của đơn lúc tạo yêu cầu. Hoàn một phần chưa được hỗ trợ: hoa hồng và
-- vé là theo dòng, và hoàn từng vé cần một mô hình riêng (ledger đảo từng dòng, thu hồi từng vé).
-- ---------------------------------------------------------------------------
CREATE TABLE refund_requests (
    id                UUID PRIMARY KEY,
    order_id          UUID        NOT NULL REFERENCES orders (id),
    user_id           UUID        NOT NULL,
    source            TEXT        NOT NULL,
    reason            TEXT        NOT NULL,
    status            TEXT        NOT NULL DEFAULT 'REQUESTED',
    admin_note        TEXT,
    refund_amount_vnd BIGINT      NOT NULL,

    -- Gọi lặp cùng một yêu cầu (khách bấm hai lần, admin gửi lại sau timeout) không tạo dòng thứ hai.
    idempotency_key   TEXT        NOT NULL,

    decided_by        UUID,
    requested_at      TIMESTAMPTZ NOT NULL DEFAULT now(),
    decided_at        TIMESTAMPTZ,

    CONSTRAINT uq_refund_idempotency UNIQUE (idempotency_key),
    CONSTRAINT ck_refund_source CHECK (source IN ('USER', 'ADMIN')),
    CONSTRAINT ck_refund_status CHECK (status IN ('REQUESTED', 'APPROVED', 'REJECTED')),
    CONSTRAINT ck_refund_amount_positive CHECK (refund_amount_vnd > 0),
    CONSTRAINT ck_refund_decided_pair CHECK ((status = 'REQUESTED') = (decided_at IS NULL)),
    CONSTRAINT ck_refund_rejected_has_note CHECK (
        status <> 'REJECTED' OR (admin_note IS NOT NULL AND length(btrim(admin_note)) > 0))
);

-- Mỗi đơn chỉ có MỘT yêu cầu đang mở, và nhiều nhất MỘT lần hoàn được duyệt. Hai index này là chốt cuối
-- chống hai yêu cầu song song hoặc hai admin cùng duyệt — kiểm ở Java là kiểm-rồi-ghi.
CREATE UNIQUE INDEX uq_refund_open_per_order     ON refund_requests (order_id) WHERE status = 'REQUESTED';
CREATE UNIQUE INDEX uq_refund_approved_per_order ON refund_requests (order_id) WHERE status = 'APPROVED';

CREATE INDEX idx_refund_order  ON refund_requests (order_id, requested_at DESC);
CREATE INDEX idx_refund_queue  ON refund_requests (requested_at) WHERE status = 'REQUESTED';
