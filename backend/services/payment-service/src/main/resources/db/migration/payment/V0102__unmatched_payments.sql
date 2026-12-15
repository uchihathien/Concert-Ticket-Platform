-- payment-service: tiền vào mà không khớp đơn nào — T2.
--
-- Vấn đề cũ: khi tiền tới muộn (intent đã CANCELLED/EXPIRED), tới thiếu, hoặc mang orderCode lạ,
-- ConfirmTransferHandler chỉ ghi một dòng bank_webhook_log rồi trả 200. Tiền thật nằm trong tài
-- khoản của nền tảng, không bút toán nào ghi nhận nó, không đơn nào bị đánh dấu, và payOS thôi giao
-- lại vì đã nhận 2xx. Muốn biết còn khoản nào chưa xử lý thì phải đọc nhật ký webhook bằng mắt.
--
-- Sau V0102: mỗi khoản như vậy có MỘT dòng ở đây, được hạch toán vào tài khoản treo (2030) của sổ cái
-- qua sự kiện payment.unmatched, và đơn liên quan (nếu có) được chuyển sang MANUAL_REVIEW.

-- ---------------------------------------------------------------------------
-- Tiền chưa xác định được chủ.
--
-- Khoá duy nhất theo (provider, provider_txn_id) là chốt idempotency của TOÀN BỘ luồng: webhook giao
-- lại, đối soát chạy lại, hai instance cùng thấy một giao dịch — tất cả đều chỉ ghi được một dòng,
-- nên sổ cái chỉ nhận một bút toán treo cho mỗi giao dịch ngân hàng.
-- ---------------------------------------------------------------------------
CREATE TABLE unmatched_payments (
    id                  UUID        PRIMARY KEY,
    provider            TEXT        NOT NULL,
    -- NOT NULL có chủ đích: không có mã giao dịch thì không có khoá chống ghi trùng, và một khoản
    -- tiền không chống trùng được là một khoản có thể bị treo hai lần trong sổ cái.
    provider_txn_id     TEXT        NOT NULL,
    payos_order_code    BIGINT,
    -- Đơn liên quan, nếu tìm được intent. NULL với orderCode lạ.
    order_id            UUID,
    reference           TEXT,
    amount_vnd          BIGINT      NOT NULL,
    -- Số tiền intent cần. Có nó thì người đối soát thấy ngay lệch bao nhiêu mà không phải tra thêm.
    expected_amount_vnd BIGINT,
    reason              TEXT        NOT NULL,
    status              TEXT        NOT NULL DEFAULT 'OPEN',
    -- Đã báo Ordering chuyển đơn sang MANUAL_REVIEW chưa. Gọi Ordering có thể hỏng; cờ này để job
    -- đối soát thử lại thay vì để đơn nằm nguyên ở trạng thái cũ.
    order_flagged       BOOLEAN     NOT NULL DEFAULT FALSE,
    raw_payload         JSONB       NOT NULL DEFAULT '{}'::jsonb,
    note                TEXT,
    detected_at         TIMESTAMPTZ NOT NULL DEFAULT now(),
    resolved_at         TIMESTAMPTZ,
    resolution_note     TEXT,

    CONSTRAINT uq_unmatched_provider_txn UNIQUE (provider, provider_txn_id),
    CONSTRAINT ck_unmatched_amount CHECK (amount_vnd > 0),
    CONSTRAINT ck_unmatched_reason CHECK (reason IN (
        'UNKNOWN_ORDER_CODE',   -- orderCode không thuộc intent nào
        'LATE_PAYMENT',         -- intent đã CANCELLED/EXPIRED khi tiền vào
        'AMOUNT_MISMATCH',      -- trả thiếu
        'DUPLICATE_PAYMENT',    -- giao dịch thứ hai trên một intent đã nhận tiền
        'ORDER_CLOSED')),       -- intent nhận tiền nhưng Ordering đã đóng đơn
    CONSTRAINT ck_unmatched_status CHECK (status IN ('OPEN', 'RESOLVED')),
    CONSTRAINT ck_unmatched_resolved CHECK ((status = 'RESOLVED') = (resolved_at IS NOT NULL))
);

-- Hàng đợi của người đối soát: chỉ những khoản còn mở.
CREATE INDEX idx_unmatched_open ON unmatched_payments (detected_at) WHERE status = 'OPEN';

-- Job thử lại việc báo Ordering: khoản có đơn mà chưa đánh dấu được.
CREATE INDEX idx_unmatched_unflagged ON unmatched_payments (detected_at)
    WHERE status = 'OPEN' AND order_id IS NOT NULL AND NOT order_flagged;

-- ---------------------------------------------------------------------------
-- Mốc đối soát gần nhất với payOS, theo từng intent.
--
-- Job đối soát cần biết intent nào đã hỏi payOS rồi để không hỏi lại mỗi 5 phút suốt nhiều ngày.
-- NULL nghĩa là chưa hỏi lần nào.
-- ---------------------------------------------------------------------------
ALTER TABLE payment_intents ADD COLUMN last_reconciled_at TIMESTAMPTZ;

CREATE INDEX idx_intent_reconcile ON payment_intents (created_at)
    WHERE payos_order_code IS NOT NULL AND status <> 'CONFIRMED';

-- ---------------------------------------------------------------------------
-- Khoá thuê (lease) cho job chạy nền.
--
-- Nhiều instance của payment-service cùng chạy một @Scheduled. Dùng bảng thay cho advisory lock của
-- PostgreSQL vì advisory lock gắn với MỘT kết nối: pool chia sẻ kết nối giữa các lời gọi, nên giữ
-- khoá qua nhiều câu lệnh (kèm các lời gọi HTTP sang payOS ở giữa) cần một kết nối chuyên dụng suốt
-- thời gian đó. Lease có hạn thì không: instance chết giữa chừng chỉ làm khoá hết hạn, không treo job.
-- ---------------------------------------------------------------------------
CREATE TABLE job_leases (
    name         TEXT        PRIMARY KEY,
    owner        TEXT        NOT NULL,
    locked_until TIMESTAMPTZ NOT NULL
);
