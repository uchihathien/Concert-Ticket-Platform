// SPDX-License-Identifier: UNLICENSED
package com.nexaticket.identity.domain.port;

import com.nexaticket.kernel.id.UserId;
import java.util.List;

/** Slug sự kiện người dùng đã lưu, mới nhất trước. */
public interface SavedEventRepository {

    List<String> list(UserId user, int limit);

    /** Lưu (hoặc đưa lên đầu nếu đã lưu). */
    void save(UserId user, String slug);

    void remove(UserId user, String slug);

    /**
     * Thêm những slug chưa có, giữ nguyên thời điểm lưu của những slug đã có trên server.
     *
     * @param slugsNewestFirst thứ tự như client đang giữ — phần tử đầu được coi là mới nhất
     */
    void addMissing(UserId user, List<String> slugsNewestFirst);

    /** Chỉ giữ {@code keep} slug mới nhất. */
    void trim(UserId user, int keep);
}
