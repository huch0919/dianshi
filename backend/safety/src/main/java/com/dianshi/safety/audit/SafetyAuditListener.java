package com.dianshi.safety.audit;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;

import com.dianshi.common.audit.AuditLogWriter;
import com.dianshi.safety.domain.SafetyEvent;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * 安全事件审计（T076，宪法「不可篡改留痕」、risk S4）。
 * <p>
 * 落痕动作（audit_log，只追加）：
 * <ul>
 *   <li>{@code SOS_TRIGGERED}：求助触发，after 含单号/课次/坐标；</li>
 *   <li>{@code SAFETY_COORDINATES_PURGED}：保留期清理坐标，after 含清理条数与截止时间
 *       （事件摘要仍保留在 {@code safety_event}）。</li>
 * </ul>
 * 审计为旁路：写失败仅告警，不阻断求助与清理主流程。
 */
@Component
public class SafetyAuditListener {

    private static final Logger log = LoggerFactory.getLogger(SafetyAuditListener.class);
    private static final long SYSTEM_ACCOUNT = 0L;
    private static final String SYSTEM_ROLE = "SYSTEM";

    private final AuditLogWriter auditLogWriter;
    private final ObjectMapper objectMapper;

    public SafetyAuditListener(AuditLogWriter auditLogWriter, ObjectMapper objectMapper) {
        this.auditLogWriter = auditLogWriter;
        this.objectMapper = objectMapper;
    }

    /** 求助触发审计（含触发时间与坐标）。 */
    public void sosTriggered(SafetyEvent event) {
        Map<String, Object> after = new LinkedHashMap<>();
        after.put("sos_no", event.sosNo());
        after.put("lesson_no", event.lessonNo());
        after.put("triggered_at", String.valueOf(event.triggeredAt()));
        after.put("latitude", event.latitude());
        after.put("longitude", event.longitude());
        append("SOS_TRIGGERED", event.sosNo(), after);
    }

    /** 坐标保留期清理审计（事件摘要保留，仅坐标被清空）。 */
    public void coordinatesPurged(int clearedCount, Instant cutoff) {
        Map<String, Object> after = new LinkedHashMap<>();
        after.put("cleared_count", clearedCount);
        after.put("cutoff", String.valueOf(cutoff));
        after.put("summary_retained", true);
        append("SAFETY_COORDINATES_PURGED", null, after);
    }

    private void append(String action, String targetNo, Map<String, Object> after) {
        try {
            auditLogWriter.append(SYSTEM_ACCOUNT, SYSTEM_ROLE, action, targetNo, null,
                    objectMapper.writeValueAsString(after), null);
        } catch (JsonProcessingException | RuntimeException failure) {
            log.warn("安全事件审计写入失败 action={} target={}", action, targetNo, failure);
        }
    }
}
