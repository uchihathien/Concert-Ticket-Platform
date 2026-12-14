-- Sự kiện khách đã lưu ("yêu thích"), đồng bộ giữa web và app.
--
-- Chỉ lưu slug: tên, ảnh, giá, ngày diễn thuộc catalog-service và client tải lại lúc hiển thị, nên
-- danh sách luôn mới và identity không phải biết gì về sự kiện. Slug của sự kiện đã gỡ chỉ đơn giản
-- không còn hiện ra (client bỏ qua slug tra không thấy).
CREATE TABLE saved_events (
    user_id    UUID        NOT NULL REFERENCES users (id) ON DELETE CASCADE,
    event_slug TEXT        NOT NULL,
    saved_at   TIMESTAMPTZ NOT NULL DEFAULT now(),
    PRIMARY KEY (user_id, event_slug),
    CONSTRAINT ck_saved_event_slug CHECK (event_slug ~ '^[a-z0-9][a-z0-9-]{0,199}$')
);

-- Danh sách đọc theo "mới lưu trước".
CREATE INDEX idx_saved_events_user_recent ON saved_events (user_id, saved_at DESC);
