package com.dianshi.common.idempotency;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.concurrent.atomic.AtomicInteger;

import com.dianshi.common.error.BusinessException;
import com.dianshi.common.error.ErrorCode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.aop.aspectj.annotation.AspectJProxyFactory;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

class IdempotentAspectTest {

    static class OrderService {

        final AtomicInteger calls = new AtomicInteger();

        @Idempotent(scope = Idempotent.Scope.ORDER)
        public String create(String orderNo) {
            calls.incrementAndGet();
            return "created:" + orderNo;
        }
    }

    private InMemoryIdempotencyRepository repository;
    private InMemoryIdempotencyStore store;
    private OrderService target;
    private OrderService proxy;

    @BeforeEach
    void setUp() {
        repository = new InMemoryIdempotencyRepository();
        store = new InMemoryIdempotencyStore();
        IdempotencyEngine engine = new IdempotencyEngine(repository, store, new ObjectMapper(), 60, 24);
        target = new OrderService();
        AspectJProxyFactory factory = new AspectJProxyFactory(target);
        factory.addAspect(new IdempotentAspect(engine, new ObjectMapper()));
        proxy = factory.getProxy();
    }

    @AfterEach
    void clearRequest() {
        RequestContextHolder.resetRequestAttributes();
    }

    private void withHeader(String key) {
        MockHttpServletRequest request = new MockHttpServletRequest();
        if (key != null) {
            request.addHeader("Idempotency-Key", key);
        }
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(request));
    }

    @Test
    void sameHeaderReplaysWithoutReinvoking() {
        withHeader("K-1");

        String first = proxy.create("A-1");
        String second = proxy.create("A-1");

        assertThat(first).isEqualTo("created:A-1");
        assertThat(second).isEqualTo("created:A-1");
        assertThat(target.calls).hasValue(1);
        assertThat(repository.records).containsKey("ORDER:K-1");
    }

    @Test
    void missingHeaderIsRejected() {
        withHeader(null);

        assertThatThrownBy(() -> proxy.create("A-2"))
                .isInstanceOf(BusinessException.class)
                .satisfies(ex -> assertThat(((BusinessException) ex).errorCode())
                        .isEqualTo(ErrorCode.BAD_REQUEST));
        assertThat(target.calls).hasValue(0);
    }
}
