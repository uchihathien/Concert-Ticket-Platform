// SPDX-License-Identifier: UNLICENSED
package com.nexaticket.inventory.domain.port;

import java.time.Instant;
import java.util.UUID;

/**
 * Cửa "còn nhận người mua mới hay không" của một suất diễn, do Catalog điều khiển.
 *
 * <p>Tách khỏi khung giờ bán ({@code sales_open_at}/{@code sales_close_at}): khung giờ là thứ ban tổ
 * chức <i>lên lịch</i>, còn cửa này là thứ họ <i>bấm</i> — rút sự kiện xuống hoặc huỷ nó. Gộp hai
 * thứ vào một cột thì publish lại không biết khôi phục giờ đóng bán nào.
 *
 * <p><b>Cả hai lệnh đều không phụ thuộc thứ tự và lặp lại được.</b> Mỗi lệnh mang một mốc theo đồng
 * hồ của Catalog, và chỉ mốc mới nhất của mỗi loại được giữ. Suất đang dừng khi và chỉ khi mốc dừng
 * không cũ hơn mốc publish. Hai loại message đi qua hai queue khác nhau, nên "rút xuống rồi bán lại
 * ngay" có thể tới nơi theo thứ tự ngược — so mốc là thứ giữ cho kết quả vẫn đúng.
 *
 * <p>Cũng không phụ thuộc việc suất đã có tồn kho hay chưa: lệnh dừng tới trước khi suất được dựng
 * vẫn được ghi lại, và suất dựng xong sẽ ở trạng thái dừng.
 */
public interface SessionSalesGate {

    /**
     * @param haltedAt mốc Catalog rút/huỷ sự kiện
     * @param reason {@code UNPUBLISHED} hoặc {@code CANCELLED} — để người vận hành đọc, không tham
     *     gia quyết định
     */
    void halt(UUID eventSessionId, Instant haltedAt, String reason);

    /** @param publishedAt mốc publish của sự kiện mà message {@code session.published} mang theo */
    void resume(UUID eventSessionId, Instant publishedAt);
}
