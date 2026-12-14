// SPDX-License-Identifier: UNLICENSED
package com.nexaticket.aichatbox.infrastructure.llm;

import static org.assertj.core.api.Assertions.assertThat;

import com.nexaticket.aichatbox.domain.model.ToolInvocation;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;

/** qwen2.5 đôi khi viết lời gọi tool vào phần chữ thay vì trường tool_calls. */
class OllamaTextualToolCallTest {

    private static final Set<String> TOOLS = Set.of("findEvents", "getEventDetails");

    @Test
    void doc_khoi_tool_call() {
        List<ToolInvocation> calls = OllamaLlmAdapter.textualToolCalls(
                "<tool_call>\n{\"name\": \"findEvents\", \"arguments\": {\"query\": \"BIGBANG\"}}\n</tool_call>",
                TOOLS);
        assertThat(calls).singleElement().satisfies(call -> {
            assertThat(call.toolName()).isEqualTo("findEvents");
            assertThat(call.stringArg("query")).isEqualTo("BIGBANG");
        });
    }

    @Test
    void ca_cau_tra_loi_chi_la_json() {
        assertThat(OllamaLlmAdapter.textualToolCalls(
                        "{\"name\":\"getEventDetails\",\"arguments\":\"{\\\"slug\\\":\\\"x\\\"}\"}", TOOLS))
                .extracting(ToolInvocation::toolName)
                .containsExactly("getEventDetails");
    }

    @Test
    void ten_la_hoac_chu_thuong_thi_khong_phai_loi_goi() {
        assertThat(OllamaLlmAdapter.textualToolCalls("{\"name\":\"deleteAll\",\"arguments\":{}}", TOOLS))
                .isEmpty();
        assertThat(OllamaLlmAdapter.textualToolCalls("Tôi sẽ tìm thông tin cho bạn. <tools></tools>", TOOLS))
                .isEmpty();
    }
}
