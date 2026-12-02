package com.dianshi.common.error;

import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.springframework.http.ResponseEntity;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * DetailBusinessException 处理验收：响应在 code/message/traceId 之外，
 * details 逐项平铺到顶层（契约 allOf Error + insufficientReason/relaxable 平铺语义），
 * 且既有 handleBusiness 的 ResponseEntity&lt;ApiResult&lt;Void&gt;&gt; 行为不受影响。
 */
class DetailBusinessExceptionTest {

    @Test
    void handlerFlattensDetailsIntoTopLevelBody() {
        GlobalExceptionHandler handler = new GlobalExceptionHandler();
        List<Map<String, Object>> relaxable = List.of(Map.of(
                "code", "DISTANCE",
                "currentValue", "3000m",
                "suggestedValue", "9000m",
                "estimatedNewCandidates", 4));
        DetailBusinessException ex = DetailBusinessException.of(
                ErrorCode.INSUFFICIENT_TEACHERS, "半径内可授课教师仅 2 位",
                Map.of("insufficientReason", "半径内可授课教师仅 2 位", "relaxable", relaxable));

        ResponseEntity<Map<String, Object>> response = handler.handleDetailBusiness(ex);

        assertThat(response.getStatusCode().value())
                .as("契约 createMatch 仅声明 409")
                .isEqualTo(409);
        Map<String, Object> body = response.getBody();
        assertThat(body).isNotNull();
        assertThat(body.get("code")).isEqualTo(42201);
        assertThat(String.valueOf(body.get("message")))
                .contains("INSUFFICIENT_TEACHERS")
                .contains("半径内可授课教师仅 2 位");
        assertThat(String.valueOf(body.get("traceId"))).isNotBlank();
        assertThat(body).as("details 平铺到响应顶层").containsEntry("insufficientReason", "半径内可授课教师仅 2 位");
        assertThat(body.get("relaxable")).asList().hasSize(1);
        assertThat(body).as("错误体不包装 data 字段").doesNotContainKey("data");
    }

    @Test
    void detailsMapIsImmutable() {
        DetailBusinessException ex = DetailBusinessException.of(
                ErrorCode.INSUFFICIENT_TEACHERS, "可用教师不足", Map.of("relaxable", List.of("BUDGET")));

        org.assertj.core.api.Assertions.assertThatThrownBy(
                        () -> ex.details().put("extra", 1))
                .isInstanceOf(UnsupportedOperationException.class);
    }

    @Test
    void nullDetailsFallBackToEmptyMap() {
        DetailBusinessException ex = DetailBusinessException.of(ErrorCode.CONFLICT, "冲突", null);

        assertThat(ex.details()).isEmpty();
    }
}
