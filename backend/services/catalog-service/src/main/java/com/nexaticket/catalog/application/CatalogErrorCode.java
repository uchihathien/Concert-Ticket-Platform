// SPDX-License-Identifier: UNLICENSED
package com.nexaticket.catalog.application;

import com.nexaticket.platform.web.error.ErrorCode;

/** Mã lỗi nghiệp vụ của catalog. Hợp đồng ổn định — không đổi, không xoá mã đã phát hành. */
public enum CatalogErrorCode implements ErrorCode {
    VENUE_NOT_FOUND(404),
    ZONE_NOT_FOUND(404),
    EVENT_NOT_FOUND(404),
    SESSION_NOT_FOUND(404),
    TICKET_TYPE_NOT_FOUND(404),
    SLUG_ALREADY_TAKEN(409),
    ZONE_ALREADY_PRICED(409),
    /** Còn vướng mắc chưa gỡ; danh sách nằm ở {@code meta.blockers}. */
    PUBLISH_BLOCKED(409),
    EVENT_NOT_PUBLISHED(409),
    INVALID_EVENT_STATE(409),
    /**
     * Suất diễn có thật nhưng sự kiện của nó không còn bán: đã rút xuống hoặc đã huỷ.
     *
     * <p>Tách khỏi {@link #SESSION_NOT_FOUND}: suất vẫn tồn tại, vé đã bán vẫn còn nguyên — chỉ là
     * không được mở thêm đơn mới. Ordering hỏi giá ở bước 3 của saga, nên đây là chốt đồng bộ
     * chặn đơn mới ngay khoảnh khắc ban tổ chức bấm huỷ, không chờ message nào tới nơi.
     */
    EVENT_NOT_ON_SALE(409),

    // --- Khung concert của nền tảng --------------------------------------

    TEMPLATE_NOT_FOUND(404),
    TEMPLATE_CODE_TAKEN(409),
    /** Khung chưa ACTIVE hoặc đã lưu trữ: tổ chức không dựng sự kiện mới từ nó được. */
    TEMPLATE_NOT_USABLE(409),
    /** Khung chưa khai khu nào nên chưa mở cho tổ chức dùng được. */
    TEMPLATE_WITHOUT_ZONE(409),
    /** Đã có địa điểm dựng từ khung này — lưu trữ được, xoá thì không. */
    TEMPLATE_IN_USE(409),

    // --- Sơ đồ khu của tổ chức -------------------------------------------

    /**
     * Sơ đồ đến từ khung của nền tảng: khu vực là kết cấu cố định, không sửa qua đường này.
     *
     * <p>409 chứ không 403: người gọi có đủ quyền, chỉ là đối tượng ở trạng thái không cho phép
     * thao tác. 403 sẽ khiến ban tổ chức đi xin cấp thêm quyền cho một việc mà không quyền nào mở
     * được.
     */
    VENUE_LAYOUT_LOCKED(409),
    /** Địa điểm đã có sự kiện từng lên bán: tồn kho bên Inventory dựng từ đúng những mã khu này. */
    VENUE_IN_USE(409),
    /** Khung không gợi ý giá cho khu này và request cũng không khai — không có giá thì không bán được. */
    ZONE_PRICE_REQUIRED(422),
    /**
     * Hình học mặt bằng không dựng được: bán kính ≤ 0, cung quét ngược, sân khấu không có bề ngang.
     *
     * <p>422 chứ không 400: request đúng cú pháp và đúng kiểu, chỉ là những con số ấy không tả nên
     * một hình có thật. Phân biệt đó là thứ cho màn hình sơ đồ nói "cung này quét ngược" thay vì
     * "dữ liệu không hợp lệ".
     */
    ZONE_LAYOUT_INVALID(422),

    // --- Ảnh bìa sự kiện --------------------------------------------------

    /**
     * Đường dẫn ảnh không dùng được: sai scheme, host lạ khi cấu hình cấm, hoặc vật thể không tồn
     * tại trong kho.
     *
     * <p>422 chứ không 400: chuỗi đúng cú pháp URL, chỉ là nó không trỏ tới một tấm ảnh dùng được.
     */
    POSTER_URL_INVALID(422),

    /**
     * Ảnh vượt trần kích thước.
     *
     * <p>Tách khỏi {@link #POSTER_URL_INVALID} vì người dùng xử lý khác hẳn: một bên là dán sai
     * đường dẫn, một bên là nén lại ảnh rồi tải lên lần nữa. Gộp chung thì màn hình chỉ nói được
     * một câu chung chung cho cả hai.
     */
    POSTER_TOO_LARGE(413),

    /**
     * Mã khuyến mãi không dùng được cho suất diễn này.
     *
     * <p>422 chứ không phải 400: request đúng cú pháp, chỉ là nội dung không thoả điều kiện nghiệp
     * vụ. Phân biệt đó quan trọng với ordering-service — nó dùng chính mã này để biết đây là câu
     * trả lời dứt khoát của Catalog, khác hẳn một cái 404 vì gọi nhầm đường dẫn.
     */
    PROMOTION_INVALID(422),

    // --- Quản lý mã khuyến mãi -------------------------------------------

    PROMOTION_NOT_FOUND(404),
    /** Tổ chức đã có mã trùng tên. Hai tổ chức khác nhau thì được trùng. */
    PROMOTION_CODE_TAKEN(409);

    private final int status;

    CatalogErrorCode(int status) {
        this.status = status;
    }

    @Override
    public String code() {
        return name();
    }

    @Override
    public int httpStatus() {
        return status;
    }
}
