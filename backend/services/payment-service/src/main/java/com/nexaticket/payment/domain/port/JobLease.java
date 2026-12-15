// SPDX-License-Identifier: UNLICENSED
package com.nexaticket.payment.domain.port;

import java.time.Duration;
import java.time.Instant;

/**
 * Khoá thuê (lease) để một job chạy nền chỉ chạy ở MỘT instance tại một thời điểm.
 *
 * <p>Có hạn, và hạn là thứ làm nó khác một khoá thường: instance giữ khoá chết giữa chừng thì khoá
 * tự hết hạn và instance khác nhận việc, không cần ai can thiệp. Đổi lại, một lần chạy dài hơn hạn
 * có thể bị chạy chồng — nên <b>khoá này chỉ là lớp tối ưu, không phải lớp đúng đắn</b>: mọi việc job
 * làm vẫn phải idempotent theo từng dòng.
 */
public interface JobLease {

    /**
     * Thử giữ khoá {@code name}.
     *
     * @param owner định danh của lần chạy này (nên là một giá trị ngẫu nhiên mới cho mỗi lần chạy);
     *     chỉ chính nó mới nhả được khoá
     * @return true nếu giữ được; false nếu đang có lần chạy khác giữ và chưa hết hạn
     */
    boolean tryAcquire(String name, String owner, Instant now, Duration ttl);

    /** Nhả khoá nếu còn là của {@code owner}; khoá đã hết hạn và bị người khác lấy thì không đụng tới. */
    void release(String name, String owner, Instant now);
}
