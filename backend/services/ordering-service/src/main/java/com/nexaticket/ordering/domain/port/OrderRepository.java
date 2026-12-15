// SPDX-License-Identifier: UNLICENSED
package com.nexaticket.ordering.domain.port;

import com.nexaticket.ordering.domain.model.Order;
import com.nexaticket.ordering.domain.model.OrderStatus;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

public interface OrderRepository {

    /**
     * @throws DuplicateHoldException khi lần giữ chỗ này đã có đơn — chốt chặn cuối cùng chống
     *     việc một lần giữ chỗ sinh hai đơn
     */
    void save(Order order);

    Optional<Order> findById(UUID orderId);

    /** Đường idempotent của saga: cùng một lần giữ chỗ chỉ có đúng một đơn. */
    Optional<Order> findByHoldId(UUID holdId);

    Optional<Order> findByPaymentReference(String paymentReference);

    List<Order> findByUser(UUID userId, int limit, int offset);

    /**
     * Trạng thái của nhiều đơn trong một lần đi database.
     *
     * <p>Chỉ trả trạng thái, không trả cả aggregate: người gọi (ticketing, lúc dựng danh sách vé
     * cho ban tổ chức) cần đúng một cột cho tới 50 đơn, và dựng 50 {@link Order} kèm dòng đơn là
     * đọc vài trăm dòng để dùng một chữ.
     *
     * <p>Đơn không tồn tại thì vắng mặt trong map, không có giá trị rỗng: "không có đơn này" khác
     * "đơn này không có trạng thái", và người gọi phải phân biệt được.
     */
    Map<UUID, String> statusesOf(Collection<UUID> orderIds);

    /**
     * Ghi trạng thái mới của đơn, <b>chỉ khi</b> đơn trong database vẫn đang ở {@code expected}.
     *
     * <p>Một câu {@code UPDATE ... WHERE id = ? AND status = ?} chứ không phải đọc-rồi-ghi: giữa
     * lúc handler đọc đơn và lúc nó ghi, webhook thanh toán, khách bấm huỷ và job hết hạn đều có
     * thể vừa đổi trạng thái đơn. Ghi không điều kiện nghĩa là bên ghi sau thắng — một đơn vừa
     * PAID bị đè về EXPIRED, hoặc ngược lại — và order.paid đã bắn vẫn nằm trong outbox.
     *
     * <p>Không còn phương thức ghi trạng thái nào không có điều kiện: đó là chủ ý, để không ai
     * quay lại cách ghi cũ mà không thấy.
     *
     * @param expected trạng thái đơn phải đang có trong database, thường là trạng thái lúc đọc
     * @return {@code true} nếu đúng một dòng được đổi; {@code false} nếu có người đổi trạng thái
     *     trước — người gọi phải đọc lại đơn và rẽ nhánh, tuyệt đối không phát sự kiện outbox
     */
    boolean updateStatus(Order order, OrderStatus expected);

    void attachPaymentReference(UUID orderId, String paymentReference);

    /**
     * Nhận các đơn đã quá hạn thanh toán để worker đóng.
     *
     * <p>Điều kiện {@code status = 'AWAITING_PAYMENT'} nằm trong chính câu lệnh, không phải kiểm
     * ở Java: giữa lúc worker đọc và lúc worker ghi, webhook có thể vừa chuyển đơn sang PAID —
     * và đóng một đơn đã nhận tiền là mất tiền của khách.
     */
    List<Order> claimExpired(Instant now, int batchSize);

    /**
     * Khoá theo mã khuyến mãi tới hết transaction. Hai khách cùng giành lượt cuối của một mã thì
     * người sau đợi người trước ghi xong rồi mới đếm, nên không cùng lọt.
     */
    void lockPromotion(UUID promotionId);

    /**
     * Số đơn đang giữ một lượt của mã: chờ thanh toán, đã trả, hoặc đang chờ xử lý tay. Đơn hết hạn
     * hay bị huỷ tự trả lượt — không cần luồng hoàn lượt riêng.
     *
     * @param userId null để đếm mọi khách
     */
    int countPromotionUses(UUID promotionId, UUID userId);

    void attachPromotion(UUID orderId, UUID promotionId);

    class DuplicateHoldException extends RuntimeException {
        public DuplicateHoldException(Throwable cause) {
            super("Lần giữ chỗ này đã có đơn hàng", cause);
        }
    }
}
