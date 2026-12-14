// SPDX-License-Identifier: UNLICENSED
package com.nexaticket.identity.application.command;

import com.nexaticket.identity.domain.port.SavedEventRepository;
import com.nexaticket.kernel.id.UserId;
import com.nexaticket.platform.security.tenant.TenantContext;
import com.nexaticket.platform.web.error.ApiException;
import com.nexaticket.platform.web.error.ErrorCode;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.regex.Pattern;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Sự kiện đã lưu của chính người đang đăng nhập — đồng bộ giữa web và app.
 *
 * <p>Không có id người dùng trên đường dẫn: id lấy từ token, nên không thể đọc hay sửa danh sách
 * của người khác. Mọi lệnh ghi trả lại danh sách mới để client thay luôn bản trên máy.
 */
@Service
public class SavedEventsHandler {

    /** Cùng trần với bản lưu trên máy của web và app. */
    public static final int MAX_SAVED = 60;

    private static final Pattern SLUG = Pattern.compile("^[a-z0-9][a-z0-9-]{0,199}$");

    private final SavedEventRepository saved;

    public SavedEventsHandler(SavedEventRepository saved) {
        this.saved = saved;
    }

    @Transactional(readOnly = true)
    public List<String> list() {
        return saved.list(currentUser(), MAX_SAVED);
    }

    @Transactional
    public List<String> save(String slug) {
        UserId user = currentUser();
        saved.save(user, requireSlug(slug));
        saved.trim(user, MAX_SAVED);
        return saved.list(user, MAX_SAVED);
    }

    @Transactional
    public List<String> remove(String slug) {
        UserId user = currentUser();
        saved.remove(user, requireSlug(slug));
        return saved.list(user, MAX_SAVED);
    }

    /**
     * Gộp danh sách đang có trên máy (lưu lúc chưa đăng nhập, hoặc trước khi có đồng bộ) vào server.
     *
     * <p>Chỉ <b>thêm</b>, không xoá: thứ đã lưu ở thiết bị khác vẫn còn. Slug sai định dạng bị bỏ qua
     * thay vì làm hỏng cả lần gộp — dữ liệu trên máy có thể cũ hoặc bị sửa tay.
     */
    @Transactional
    public List<String> merge(List<String> slugsNewestFirst) {
        UserId user = currentUser();
        LinkedHashSet<String> valid = new LinkedHashSet<>();
        if (slugsNewestFirst != null) {
            for (String slug : slugsNewestFirst) {
                if (slug != null && SLUG.matcher(slug).matches() && valid.size() < MAX_SAVED) {
                    valid.add(slug);
                }
            }
        }
        saved.addMissing(user, List.copyOf(valid));
        saved.trim(user, MAX_SAVED);
        return saved.list(user, MAX_SAVED);
    }

    private static String requireSlug(String slug) {
        if (slug == null || !SLUG.matcher(slug).matches()) {
            throw new ApiException(ErrorCode.Common.VALIDATION_FAILED, "Mã sự kiện không hợp lệ");
        }
        return slug;
    }

    private static UserId currentUser() {
        return TenantContext.requireAuthenticated().userId();
    }
}
