package com.dianshi.booking.web;

import static org.hamcrest.Matchers.containsString;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.dianshi.booking.app.LessonConfirmService;
import com.dianshi.booking.app.OrderRefundService;
import com.dianshi.booking.app.OrderService;
import com.dianshi.booking.app.OrderView;
import com.dianshi.booking.app.SwitchTeacherService;
import com.dianshi.common.audit.AuditContext;
import com.dianshi.common.error.BusinessException;
import com.dianshi.common.error.ErrorCode;
import com.dianshi.common.error.GlobalExceptionHandler;
import com.dianshi.settlement.port.SettlementPort;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.http.converter.StringHttpMessageConverter;
import org.springframework.http.converter.json.MappingJackson2HttpMessageConverter;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

/**
 * T041 验收（MockMvc standalone + GlobalExceptionHandler）：
 * <ul>
 *   <li>缺 Idempotency-Key → 400；</li>
 *   <li>非 CREATED 订单 → 409；</li>
 *   <li>R1 闸门关闭（settlement 返回 503）→ 503/50300；</li>
 *   <li>成功返回契约 WechatPayParams（JSON 键 {@code package}）。</li>
 * </ul>
 */
class WechatPayEndpointTest {

    private static final long GUARDIAN = 200L;
    private static final String ORDER_NO = "O202612100001";

    private OrderService orderService;
    private SettlementPort settlementPort;
    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        orderService = mock(OrderService.class);
        settlementPort = mock(SettlementPort.class);
        ObjectMapper mapper = new ObjectMapper()
                .registerModule(new JavaTimeModule())
                .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);
        mockMvc = MockMvcBuilders.standaloneSetup(new OrderController(
                        orderService, mock(LessonConfirmService.class),
                        mock(OrderRefundService.class), mock(SwitchTeacherService.class),
                        settlementPort))
                .setControllerAdvice(new GlobalExceptionHandler())
                .setMessageConverters(new MappingJackson2HttpMessageConverter(mapper),
                        new StringHttpMessageConverter())
                .build();
        AuditContext.set(GUARDIAN, "GUARDIAN");
    }

    @AfterEach
    void tearDown() {
        AuditContext.clear();
    }

    @Test
    @DisplayName("缺少 Idempotency-Key → 400")
    void missingIdempotencyKeyRejected() throws Exception {
        mockMvc.perform(post("/v1/orders/{orderNo}/wechat-pay-params", ORDER_NO))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value(40000))
                .andExpect(jsonPath("$.message").value(containsString("Idempotency-Key")));
    }

    @Test
    @DisplayName("非 CREATED 订单 → 409")
    void nonCreatedOrderRejected() throws Exception {
        when(orderService.getOrder(ORDER_NO, GUARDIAN)).thenReturn(order("PAID"));

        mockMvc.perform(post("/v1/orders/{orderNo}/wechat-pay-params", ORDER_NO)
                        .header("Idempotency-Key", "idem-1"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value(40900))
                .andExpect(jsonPath("$.message").value(containsString("非 CREATED")));
    }

    @Test
    @DisplayName("R1 闸门关闭：settlement 返回 503 → HTTP 503 / 50300")
    void gateClosedReturns503() throws Exception {
        when(orderService.getOrder(ORDER_NO, GUARDIAN)).thenReturn(order("CREATED"));
        when(settlementPort.requestWechatPayParams(eq(ORDER_NO), anyLong(), eq(GUARDIAN), anyString()))
                .thenThrow(new BusinessException(ErrorCode.SERVICE_UNAVAILABLE,
                        "微信支付入托管通道未启用（R1 闸门关闭）"));

        mockMvc.perform(post("/v1/orders/{orderNo}/wechat-pay-params", ORDER_NO)
                        .header("Idempotency-Key", "idem-1"))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.code").value(50300))
                .andExpect(jsonPath("$.message").value(containsString("R1 闸门关闭")));
    }

    @Test
    @DisplayName("成功返回契约 WechatPayParams，JSON 键为 package")
    void returnsPayParams() throws Exception {
        when(orderService.getOrder(ORDER_NO, GUARDIAN)).thenReturn(order("CREATED"));
        when(settlementPort.requestWechatPayParams(eq(ORDER_NO), anyLong(), eq(GUARDIAN), eq("idem-1")))
                .thenReturn(new SettlementPort.WechatPayParams(ORDER_NO, "1700000000", "nonce-1",
                        "prepay_id=wx123", "RSA", "sign-1", "TXN-001"));

        mockMvc.perform(post("/v1/orders/{orderNo}/wechat-pay-params", ORDER_NO)
                        .header("Idempotency-Key", "idem-1"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.orderNo").value(ORDER_NO))
                .andExpect(jsonPath("$.data.timeStamp").value("1700000000"))
                .andExpect(jsonPath("$.data.nonceStr").value("nonce-1"))
                .andExpect(jsonPath("$.data.package").value("prepay_id=wx123"))
                .andExpect(jsonPath("$.data.signType").value("RSA"))
                .andExpect(jsonPath("$.data.paySign").value("sign-1"))
                .andExpect(jsonPath("$.data.escrowTxnNo").value("TXN-001"));
    }

    private static OrderView order(String status) {
        return new OrderView(ORDER_NO, status, 10, 12_000L, 120_000L, 800, null, "STANDARD");
    }
}
