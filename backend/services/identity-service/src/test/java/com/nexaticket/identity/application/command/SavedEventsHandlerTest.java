// SPDX-License-Identifier: UNLICENSED
package com.nexaticket.identity.application.command;

import static com.nexaticket.identity.application.support.Fixtures.errorCode;
import static com.nexaticket.identity.application.support.Fixtures.newUser;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.nexaticket.identity.domain.port.SavedEventRepository;
import com.nexaticket.kernel.id.UserId;
import com.nexaticket.platform.security.tenant.TenantContextFixture;
import com.nexaticket.platform.web.error.ErrorCode;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class SavedEventsHandlerTest {

    private final SavedEventRepository repo = mock(SavedEventRepository.class);
    private final SavedEventsHandler handler = new SavedEventsHandler(repo);

    @AfterEach
    void clear() {
        TenantContextFixture.clear();
    }

    @Test
    @DisplayName("lưu: theo id trong phiên, cắt về 60, trả lại danh sách mới")
    void luu() {
        UserId me = newUser();
        TenantContextFixture.customer(me);
        when(repo.list(me, 60)).thenReturn(List.of("live-2", "show-a"));

        assertThat(handler.save("live-2")).containsExactly("live-2", "show-a");

        verify(repo).save(me, "live-2");
        verify(repo).trim(me, 60);
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "Hoa-Hoa", "a b", "-dau-gach", "../x", "a/b"})
    @DisplayName("slug sai định dạng: 400, không chạm database")
    void slug_sai(String slug) {
        TenantContextFixture.customer(newUser());

        assertThatThrownBy(() -> handler.save(slug)).has(errorCode(ErrorCode.Common.VALIDATION_FAILED));
        assertThatThrownBy(() -> handler.remove(slug)).has(errorCode(ErrorCode.Common.VALIDATION_FAILED));
        verify(repo, never()).save(any(), any());
        verify(repo, never()).remove(any(), any());
    }

    @Test
    @DisplayName("gộp: bỏ slug hỏng và trùng, giữ thứ tự, tối đa 60, chỉ thêm không xoá")
    void gop() {
        UserId me = newUser();
        TenantContextFixture.customer(me);
        List<String> local = new ArrayList<>(List.of("b", "a", "b", "XẤU", "c"));
        for (int i = 0; i < 70; i++) {
            local.add("su-kien-" + i);
        }

        handler.merge(local);

        @SuppressWarnings("unchecked")
        org.mockito.ArgumentCaptor<List<String>> added = org.mockito.ArgumentCaptor.forClass(List.class);
        verify(repo).addMissing(org.mockito.ArgumentMatchers.eq(me), added.capture());
        assertThat(added.getValue()).hasSize(60).startsWith("b", "a", "c", "su-kien-0");
        verify(repo).trim(me, 60);
        verify(repo, never()).remove(any(), any());
    }

    @Test
    @DisplayName("chưa đăng nhập: bị từ chối trước khi chạm database")
    void chua_dang_nhap() {
        assertThatThrownBy(handler::list).isInstanceOf(RuntimeException.class);
        verify(repo, never()).list(any(), org.mockito.ArgumentMatchers.anyInt());
    }
}
