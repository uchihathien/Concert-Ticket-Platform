// SPDX-License-Identifier: UNLICENSED
package com.nexaticket.ordering.domain.port;

import java.util.List;
import java.util.UUID;

/**
 * Gọi inventory-service. Đây là Anti-Corruption Layer: kiểu dữ liệu ở đây là của Ordering, không
 * phải bản sao DTO của Inventory.
 */
public interface InventoryPort {

    /**
     * Giữ chỗ → đặt chỗ. Idempotent theo {@code orderId} ở phía Inventory.
     *
     * @throws RemoteCallException khi mạng hỏng hoặc service không phản hồi trong hạn
     * @throws SeatsUnavailableException khi Inventory từ chối vì lý do nghiệp vụ
     */
    Reservation reserve(UUID orderId, UUID holdId, UUID userId);

    /** Bù trừ: nhả chỗ. Phải idempotent — job quét có thể gọi lại nhiều lần. */
    void cancelReservation(UUID orderId);

    /**
     * Giành lại ghế cho một đơn đã bị nhả (hết hạn / huỷ) nhưng sau đó admin xác nhận tiền đã vào đúng đơn.
     * Idempotent: đã SETTLED thì không đổi gì.
     *
     * <p>All-or-nothing: chỉ thành công khi <b>mọi</b> ghế của đơn còn trống (hoặc vẫn đang được đơn giữ).
     * Một ghế đã bán cho người khác thì cả lần giành thất bại và không ghế nào bị đụng tới.
     *
     * @throws SeatsUnavailableException (mã {@code SEAT_UNAVAILABLE}) khi có ghế đã thuộc về người khác — đơn
     *     không thể được xác nhận, chỉ còn đường hoàn tiền
     * @throws RemoteCallException khi mạng hỏng; chưa biết đã giành được hay chưa, và gọi lại là an toàn
     */
    void reclaimReservation(UUID orderId);

    /**
     * Chi tiết chỗ đã đặt, đủ để dựng dòng đơn hàng mà không cần gọi thêm lần nữa.
     *
     * @param eventId sự kiện của suất diễn. Ordering không dùng, nhưng nó phải đi kèm mọi sự kiện
     *     {@code order.*} để read model doanh thu ghi được — và Inventory là chỗ duy nhất trên
     *     đường checkout đã sẵn có giá trị này.
     */
    record Reservation(UUID eventSessionId, UUID eventId, UUID organizationId, List<Seat> seats) {}

    record Seat(
            UUID sessionSeatId,
            String seatCode,
            String zoneCode,
            String admissionType,
            String seatLabel,
            UUID ticketTypeId,
            String ticketTypeName,
            long priceVnd) {}

    /** Inventory từ chối có lý do nghiệp vụ — bù trừ không cần, chỉ trả lỗi cho khách. */
    class SeatsUnavailableException extends RuntimeException {
        private final String code;

        public SeatsUnavailableException(String code, String message) {
            super(message);
            this.code = code;
        }

        public String code() {
            return code;
        }
    }
}
