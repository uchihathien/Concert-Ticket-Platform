// SPDX-License-Identifier: UNLICENSED
package com.nexaticket.identity.interfaces.rest;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;

/** {@code /v1/me/saved-events}: danh tính chỉ lấy từ token, mọi lệnh ghi trả danh sách mới. */
class SavedEventsControllerTest extends RestSliceTestBase {

    @Test
    @DisplayName("không có token: 401 ở mọi phương thức, handler không được gọi")
    void can_dang_nhap() throws Exception {
        mvc.perform(get("/v1/me/saved-events")).andExpect(status().isUnauthorized());
        mvc.perform(put("/v1/me/saved-events/live-2")).andExpect(status().isUnauthorized());
        mvc.perform(delete("/v1/me/saved-events/live-2")).andExpect(status().isUnauthorized());
        mvc.perform(post("/v1/me/saved-events/merge")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"slugs\":[]}"))
                .andExpect(status().isUnauthorized());
        verifyNoInteractions(savedEvents);
    }

    @Test
    @DisplayName("GET và PUT trả {slugs:[...]} theo thứ tự handler đưa")
    void doc_va_luu() throws Exception {
        when(savedEvents.list()).thenReturn(List.of("b", "a"));
        when(savedEvents.save("live-2")).thenReturn(List.of("live-2", "b", "a"));

        mvc.perform(get("/v1/me/saved-events").header(AUTH, asCustomer()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.slugs[0]").value("b"));
        mvc.perform(put("/v1/me/saved-events/live-2").header(AUTH, asCustomer()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.slugs.length()").value(3))
                .andExpect(jsonPath("$.slugs[0]").value("live-2"));
    }

    @Test
    @DisplayName("gộp: thiếu mảng slugs là 400, handler không được gọi")
    void gop_thieu_truong() throws Exception {
        mvc.perform(post("/v1/me/saved-events/merge")
                        .header(AUTH, asCustomer())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
        verify(savedEvents, never()).merge(any());
    }

    @Test
    @DisplayName("gộp: chuyển nguyên danh sách cho handler")
    void gop() throws Exception {
        when(savedEvents.merge(List.of("x", "y"))).thenReturn(List.of("tren-server", "x", "y"));

        mvc.perform(post("/v1/me/saved-events/merge")
                        .header(AUTH, asCustomer())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"slugs\":[\"x\",\"y\"]}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.slugs[0]").value("tren-server"));
    }
}
