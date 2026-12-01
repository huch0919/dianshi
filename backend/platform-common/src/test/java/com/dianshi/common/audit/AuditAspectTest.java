package com.dianshi.common.audit;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.aop.aspectj.annotation.AspectJProxyFactory;

class AuditAspectTest {

    static class SampleService {

        @Audited(action = "TEACHER_VERIFY_REJECT", targetType = "TEACHER")
        public AuditOutcome<String> reject(String reason) {
            return AuditOutcome.of("T-1", Map.of("status", "PENDING"),
                    Map.of("status", "REJECTED"), reason, "done");
        }

        @Audited(action = "EXPORT_CREATE")
        public String createExport() {
            return "task-1";
        }
    }

    record Captured(Long actorId, String role, String action, String targetNo,
                    String before, String after, String reason) {
    }

    private final List<Captured> captured = new ArrayList<>();
    private final ObjectMapper objectMapper = new ObjectMapper();

    private SampleService proxy() {
        AuditLogWriter writer = new AuditLogWriter(null) {
            @Override
            public void append(Long actorAccountId, String actorRole, String action, String targetNo,
                               String beforeJson, String afterJson, String reason) {
                captured.add(new Captured(actorAccountId, actorRole, action, targetNo,
                        beforeJson, afterJson, reason));
            }
        };
        AspectJProxyFactory factory = new AspectJProxyFactory(new SampleService());
        factory.addAspect(new AuditAspect(writer, objectMapper));
        return factory.getProxy();
    }

    @AfterEach
    void clearContext() {
        AuditContext.clear();
    }

    @Test
    void recordsOperatorBeforeAfterAndUnwrapsData() throws Exception {
        AuditContext.set(7L, "OPS");

        AuditOutcome<?> outcome = (AuditOutcome<?>) proxy().reject("资料不全");
        Object data = outcome.data();

        assertThat(data).isEqualTo("done");
        assertThat(captured).hasSize(1);
        Captured row = captured.get(0);
        assertThat(row.actorId()).isEqualTo(7L);
        assertThat(row.role()).isEqualTo("OPS");
        assertThat(row.action()).isEqualTo("TEACHER_VERIFY_REJECT");
        assertThat(row.targetNo()).isEqualTo("T-1");
        assertThat(objectMapper.readTree(row.before()).get("status").asText()).isEqualTo("PENDING");
        assertThat(objectMapper.readTree(row.after()).get("status").asText()).isEqualTo("REJECTED");
        assertThat(row.reason()).isEqualTo("资料不全");
    }

    @Test
    void plainResultIsRecordedWithSystemActor() throws Exception {
        String data = proxy().createExport();

        assertThat(data).isEqualTo("task-1");
        assertThat(captured).hasSize(1);
        assertThat(captured.get(0).actorId()).isNull();
        assertThat(captured.get(0).role()).isEqualTo("SYSTEM");
        assertThat(objectMapper.readTree(captured.get(0).after()).asText()).isEqualTo("task-1");
    }
}
