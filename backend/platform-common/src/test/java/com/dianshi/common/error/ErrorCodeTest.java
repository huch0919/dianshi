package com.dianshi.common.error;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.springframework.http.ResponseEntity;

class ErrorCodeTest {

    @Test
    void errorCodesCarryHttpStatus() {
        assertThat(ErrorCode.IDEM_CONFLICT.code()).isEqualTo(40901);
        assertThat(ErrorCode.IDEM_CONFLICT.httpStatus()).isEqualTo(409);
        assertThat(ErrorCode.ILLEGAL_STATE_TRANSITION.httpStatus()).isEqualTo(409);
        assertThat(ErrorCode.FORBIDDEN.httpStatus()).isEqualTo(403);
        assertThat(ErrorCode.INTERNAL_ERROR.httpStatus()).isEqualTo(500);
    }

    @Test
    void businessExceptionResponseHasCodeMessageTraceId() {
        GlobalExceptionHandler handler = new GlobalExceptionHandler();

        ResponseEntity<ApiResult<Void>> response =
                handler.handleBusiness(new BusinessException(ErrorCode.FORBIDDEN, "越权访问"));

        assertThat(response.getStatusCode().value()).isEqualTo(403);
        ApiResult<Void> body = response.getBody();
        assertThat(body).isNotNull();
        assertThat(body.code()).isEqualTo(ErrorCode.FORBIDDEN.code());
        assertThat(body.message()).contains("FORBIDDEN").contains("越权访问");
        assertThat(body.traceId()).isNotBlank();
    }

    @Test
    void unexpectedExceptionDoesNotLeakDetail() {
        GlobalExceptionHandler handler = new GlobalExceptionHandler();

        ResponseEntity<ApiResult<Void>> response = handler.handleUnexpected(new RuntimeException("db password=123"));

        assertThat(response.getStatusCode().value()).isEqualTo(500);
        assertThat(response.getBody()).isNotNull();
        assertThat(response.getBody().message()).doesNotContain("password");
        assertThat(response.getBody().traceId()).isNotBlank();
    }
}
