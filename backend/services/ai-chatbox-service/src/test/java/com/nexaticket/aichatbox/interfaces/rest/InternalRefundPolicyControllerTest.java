// SPDX-License-Identifier: UNLICENSED
package com.nexaticket.aichatbox.interfaces.rest;

import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.nexaticket.aichatbox.application.knowledge.KnowledgeBaseUseCase;
import com.nexaticket.aichatbox.application.knowledge.KnowledgeViews;
import com.nexaticket.aichatbox.support.WebSliceTestBase;
import com.nexaticket.platform.security.tenant.InternalApiFilter;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

/**
 * Chính sách hoàn vé cho ordering-service ({@code /internal/refund-policies/{eventId}}).
 *
 * <p>Hai điều không được sai: (1) "chưa khai" phải khác "đã khai là không hoàn" — ordering mở yêu cầu cho người
 * xem xét ở trường hợp đầu, và từ chối thẳng ở trường hợp sau; (2) đường này chỉ mở cho service nội bộ.
 */
@WebMvcTest(controllers = InternalRefundPolicyController.class)
@TestPropertySource(properties = "nexaticket.internal.shared-secret=" + WebSliceTestBase.INTERNAL_SECRET)
class InternalRefundPolicyControllerTest extends WebSliceTestBase {

    private static final UUID EVENT = UUID.fromString("22222222-2222-4222-a222-222222222222");

    @MockitoBean
    KnowledgeBaseUseCase knowledge;

    @BeforeEach
    void resetKnowledge() {
        reset(knowledge);
    }

    @Test
    @DisplayName("Quy định đã công bố có hoàn vé trong 48 giờ: defined=true, allowed=true, windowHours=48")
    void co_quy_dinh() throws Exception {
        when(knowledge.publishedRefundPolicy(EVENT))
                .thenReturn(Optional.of(new KnowledgeViews.RefundPolicyRow(true, 48)));

        mvc.perform(get("/internal/refund-policies/" + EVENT).header(InternalApiFilter.HEADER, INTERNAL_SECRET))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.defined").value(true))
                .andExpect(jsonPath("$.allowed").value(true))
                .andExpect(jsonPath("$.windowHours").value(48));
    }

    @Test
    @DisplayName("Đã khai là KHÔNG hoàn: defined=true, allowed=false — khác với chưa khai")
    void khong_hoan() throws Exception {
        when(knowledge.publishedRefundPolicy(EVENT))
                .thenReturn(Optional.of(new KnowledgeViews.RefundPolicyRow(false, 0)));

        mvc.perform(get("/internal/refund-policies/" + EVENT).header(InternalApiFilter.HEADER, INTERNAL_SECRET))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.defined").value(true))
                .andExpect(jsonPath("$.allowed").value(false));
    }

    @Test
    @DisplayName("Chưa có quy định đã công bố: 200 với defined=false (không phải 404, không phải allowed=false)")
    void chua_khai() throws Exception {
        when(knowledge.publishedRefundPolicy(EVENT)).thenReturn(Optional.empty());

        mvc.perform(get("/internal/refund-policies/" + EVENT).header(InternalApiFilter.HEADER, INTERNAL_SECRET))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.defined").value(false))
                .andExpect(jsonPath("$.allowed").value(false))
                .andExpect(jsonPath("$.windowHours").value(0));
    }

    @Test
    @DisplayName("Không mang bí mật nội bộ: 404 và không tra cứu gì")
    void khong_co_bi_mat() throws Exception {
        mvc.perform(get("/internal/refund-policies/" + EVENT)).andExpect(status().isNotFound());

        verifyNoInteractions(knowledge);
    }

    @Test
    @DisplayName("Người dùng đăng nhập bình thường (có JWT) nhưng không có bí mật: vẫn 404")
    void jwt_khong_thay_duoc_bi_mat() throws Exception {
        String token = tokenFor(UUID.randomUUID(), Map.of(), false);

        mvc.perform(get("/internal/refund-policies/" + EVENT).header("Authorization", "Bearer " + token))
                .andExpect(status().isNotFound());

        verifyNoInteractions(knowledge);
    }
}
