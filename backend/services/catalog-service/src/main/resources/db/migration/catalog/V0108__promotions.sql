-- Mã khuyến mãi của ban tổ chức.
--
-- Mã thuộc về MỘT tổ chức và chỉ giảm được vé của tổ chức đó: một mã "GIAM50" do tổ chức A phát
-- không được giảm vé của tổ chức B, kể cả khi B cũng có mã trùng tên. Vì vậy unique là
-- (organization_id, code) chứ không phải code toàn hệ thống.
--
-- event_id NULL nghĩa là áp cho mọi sự kiện của tổ chức; có giá trị thì chỉ áp cho sự kiện đó.
--
-- Số lượt đã dùng KHÔNG nằm ở đây. Một lượt dùng là một đơn hàng, và đơn hàng sống ở Ordering —
-- Ordering đếm đơn theo promotion_id khi ghi đơn. Giữ một bộ đếm ở Catalog sẽ phải giảm lại mỗi
-- khi đơn hết hạn hay bị huỷ, tức là thêm một luồng sự kiện chỉ để hai con số khỏi lệch nhau.
CREATE TABLE promotions (
    id                 UUID PRIMARY KEY,
    organization_id    UUID        NOT NULL,
    code               TEXT        NOT NULL,
    name               TEXT        NOT NULL,
    description        TEXT,

    discount_type      TEXT        NOT NULL,
    -- PERCENT: phần trăm (1..100). FIXED_AMOUNT: số đồng.
    discount_value     BIGINT      NOT NULL,
    -- Trần giảm cho mã phần trăm; NULL là không trần.
    max_discount_vnd   BIGINT,
    min_order_vnd      BIGINT      NOT NULL DEFAULT 0,

    event_id           UUID REFERENCES events (id) ON DELETE CASCADE,

    starts_at          TIMESTAMPTZ,
    ends_at            TIMESTAMPTZ,

    usage_limit        INTEGER,
    per_customer_limit INTEGER,

    active             BOOLEAN     NOT NULL DEFAULT TRUE,
    created_at         TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at         TIMESTAMPTZ NOT NULL DEFAULT now(),

    CONSTRAINT ck_promotion_type CHECK (discount_type IN ('PERCENT', 'FIXED_AMOUNT')),
    CONSTRAINT ck_promotion_value CHECK (
        discount_value > 0 AND (discount_type <> 'PERCENT' OR discount_value <= 100)),
    CONSTRAINT ck_promotion_code CHECK (code = upper(code) AND code ~ '^[A-Z0-9_-]{3,32}$'),
    CONSTRAINT ck_promotion_window CHECK (starts_at IS NULL OR ends_at IS NULL OR starts_at < ends_at),
    CONSTRAINT ck_promotion_limits CHECK (
        (usage_limit IS NULL OR usage_limit > 0)
        AND (per_customer_limit IS NULL OR per_customer_limit > 0)
        AND (max_discount_vnd IS NULL OR max_discount_vnd > 0)
        AND min_order_vnd >= 0)
);

CREATE UNIQUE INDEX ux_promotions_org_code ON promotions (organization_id, code);
CREATE INDEX ix_promotions_event ON promotions (event_id) WHERE event_id IS NOT NULL;
