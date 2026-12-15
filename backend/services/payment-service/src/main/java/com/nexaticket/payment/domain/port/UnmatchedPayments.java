// SPDX-License-Identifier: UNLICENSED
package com.nexaticket.payment.domain.port;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * Sổ ghi nhận tiền đã vào tài khoản nhưng <b>không thể gắn vào một đơn đang chờ tiền</b>.
 *
 * <p>Trước đây những khoản này chỉ để lại một dòng {@code bank_webhook_log} rồi biến mất khỏi mọi
 * tầm nhìn: nền tảng giữ tiền của khách, sổ cái không biết, không đơn nào bị đánh dấu. Một khoản
 * ở đây là một <b>khoản nợ chưa có chủ</b> — nên ghi nhận nó đồng nghĩa với việc ghi vào tài khoản
 * treo của sổ cái và đẩy đơn liên quan sang đối soát tay.
 *
 * <p>Cổng này ở domain chứ không phải một câu SQL rải trong handler, vì {@link #recordIfAbsent} giữ
 * một cam kết mà mọi nơi gọi đều dựa vào: <b>một giao dịch ngân hàng chỉ được ghi một lần</b>, bất kể
 * webhook giao lại bao nhiêu lần hay đối soát và webhook chạy đua nhau.
 */
public interface UnmatchedPayments {

    /**
     * Ghi một khoản chưa khớp, <b>và</b> phát sự kiện {@code payment.unmatched} để sổ cái hạch toán
     * vào tài khoản treo — hai việc này nằm trong cùng một transaction (outbox), nên không có khoản
     * nào được ghi mà sổ cái không biết, và ngược lại.
     *
     * <p>Idempotent theo {@code (provider, providerTxnId)}: lần gọi thứ hai cho cùng giao dịch không
     * ghi gì và không phát gì.
     *
     * @return true nếu đây là lần đầu giao dịch này được ghi nhận; false nếu đã có từ trước
     */
    boolean recordIfAbsent(Unmatched payment);

    /** Đánh dấu Ordering đã chuyển đơn của khoản này sang MANUAL_REVIEW. */
    void markOrderFlagged(UUID id);

    /**
     * Những khoản còn mở, có đơn, mà việc báo Ordering chưa thành công (Ordering không phản hồi lúc
     * webhook tới). Job đối soát thử lại chúng.
     */
    List<Unmatched> findAwaitingOrderFlag(int batchSize);

    // --- Giải quyết (V0103): admin chọn CONFIRM_PAID / REFUND / REJECT ---

    /** Quyết định của admin. Khớp {@code ck_unmatched_decision}. */
    enum Decision {
        /** Tiền đúng là của đơn → đơn thành PAID. */
        CONFIRM_PAID,
        /** Trả lại khách → lệnh chuyển khoản hoàn. */
        REFUND,
        /** Đóng mà không hạch toán; bắt buộc có ghi chú. */
        REJECT
    }

    /** Khớp {@code ck_unmatched_status}. */
    enum Status {
        PENDING,
        RESOLVED_PAID,
        RESOLVED_REFUNDED,
        REJECTED;

        public boolean isResolved() {
            return this != PENDING;
        }
    }

    /** Một dòng đọc ra từ database, đủ để admin xem và handler quyết định. */
    record Stored(
            UUID id,
            String provider,
            String providerTxnId,
            Long payosOrderCode,
            UUID orderId,
            String reference,
            long amountVnd,
            Long expectedAmountVnd,
            Reason reason,
            Status status,
            Decision resolvingDecision,
            UUID resolvedBy,
            String resolutionNote,
            boolean orderFlagged,
            Instant detectedAt,
            Instant resolvedAt) {}

    Optional<Stored> findById(UUID id);

    /** Mới phát hiện trước (cũ nhất lên đầu) — hàng đợi của người đối soát. */
    List<Stored> findByStatus(Status status, int limit);

    /**
     * Chốt quyết định cho khoản này, <b>chỉ khi</b> nó còn PENDING và chưa ai chốt quyết định khác
     * ({@code resolving_decision IS NULL OR = decision}). Gọi lại với cùng quyết định cũng thành công, để một
     * lần xử lý dở (Ordering lỗi mạng giữa chừng) làm nốt được.
     *
     * @return false nếu đã giải quyết xong, hoặc một quyết định khác đã giữ chỗ — người gọi đọc lại để biết
     */
    boolean claim(UUID id, Decision decision);

    /** Nhả chốt khi Ordering từ chối dứt khoát: quyết định khác lại được thử. Chỉ nhả khi còn PENDING. */
    void releaseClaim(UUID id, Decision decision);

    /**
     * Đóng khoản này với kết cục cuối, <b>chỉ khi</b> nó còn PENDING và đang được chốt đúng {@code decision}.
     * Phải gọi bên trong transaction cùng với sự kiện outbox và (nếu có) lệnh chuyển khoản.
     *
     * @return false nếu có ai đó đã đóng nó trước — người gọi phải rollback phần còn lại
     */
    boolean resolve(UUID id, Status finalStatus, Decision decision, UUID adminId, String note, Instant at);

    /** Phát {@code payment.unmatched-resolved} — cùng transaction với {@link #resolve}. */
    void publishResolved(Stored before, Status finalStatus, Decision decision, UUID adminId, Instant at);

    /**
     * @param orderId đơn liên quan; null khi orderCode không thuộc intent nào
     * @param expectedAmountVnd số tiền intent cần; null khi không có intent
     * @param orderAlreadyFlagged Ordering đã tự chuyển đơn sang MANUAL_REVIEW (nhánh
     *     {@link Reason#ORDER_CLOSED}) nên không cần gọi lại
     * @param rawJson payload nguyên văn của lần báo có; ghi vào cột jsonb nên người gọi phải đảm bảo
     *     là JSON, hoặc để null
     */
    record Unmatched(
            UUID id,
            String provider,
            String providerTxnId,
            Long payosOrderCode,
            UUID orderId,
            String reference,
            long amountVnd,
            Long expectedAmountVnd,
            Reason reason,
            boolean orderAlreadyFlagged,
            String rawJson,
            String note,
            Instant detectedAt) {}

    /** Vì sao khoản tiền này không gắn được vào đơn. Khớp với {@code ck_unmatched_reason}. */
    enum Reason {
        /** orderCode không thuộc intent nào của ta. */
        UNKNOWN_ORDER_CODE,
        /** Intent đã CANCELLED/EXPIRED khi tiền vào. */
        LATE_PAYMENT,
        /** Tiền vào ít hơn số phải trả. */
        AMOUNT_MISMATCH,
        /** Giao dịch thứ hai trên một intent đã nhận tiền — khách chuyển hai lần. */
        DUPLICATE_PAYMENT,
        /** Intent nhận tiền hợp lệ nhưng Ordering đã đóng đơn trước đó. */
        ORDER_CLOSED;

        /**
         * Có cần chuyển đơn sang MANUAL_REVIEW không.
         *
         * <p>{@link #DUPLICATE_PAYMENT} thì không: đơn đã PAID và vé đã phát, khoản dư là tiền thừa
         * của khách chứ không phải vấn đề của đơn. {@link #UNKNOWN_ORDER_CODE} không có đơn nào để
         * đánh dấu.
         */
        public boolean flagsOrder() {
            return this == LATE_PAYMENT || this == AMOUNT_MISMATCH;
        }
    }
}
