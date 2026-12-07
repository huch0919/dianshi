package com.dianshi.settlement.audit;

import java.util.LinkedHashMap;
import java.util.Map;

import com.dianshi.common.audit.AuditLogWriter;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * 资金动作审计（T055，FR-040「资金链路留痕」）。
 * <p>
 * 结算、退款受理与对账差异一律落 audit_log（只追加），after 载荷含金额与外部流水号；
 * 审计为旁路：写失败仅告警，不阻断资金主流程。
 * </p>
 */
@Component
public class SettlementAuditListener {

    private static final Logger log = LoggerFactory.getLogger(SettlementAuditListener.class);
    private static final long SYSTEM_ACCOUNT = 0L;
    private static final String SYSTEM_ROLE = "SYSTEM";

    private final AuditLogWriter auditLogWriter;
    private final ObjectMapper objectMapper;

    public SettlementAuditListener(AuditLogWriter auditLogWriter, ObjectMapper objectMapper) {
        this.auditLogWriter = auditLogWriter;
        this.objectMapper = objectMapper;
    }

    /** 课次结算入账审计：教师到手、平台服务费与费率。 */
    public void settleRecorded(String orderNo, String lessonNo, long netAmount, long feeAmount, int feeBps) {
        Map<String, Object> after = new LinkedHashMap<>();
        after.put("orderNo", orderNo);
        after.put("lessonNo", lessonNo);
        after.put("netAmount", netAmount);
        after.put("platformFee", feeAmount);
        after.put("feeBps", feeBps);
        append("SETTLE_LESSON", lessonNo, after);
    }

    /** 退款受理审计（试课 / 未消课部分退款）：金额、退款单号与外部流水号。 */
    public void refundAccepted(String refundNo, String referenceNo, long amountCents, String status) {
        Map<String, Object> after = new LinkedHashMap<>();
        after.put("refundNo", refundNo);
        after.put("referenceNo", referenceNo);
        after.put("amount", amountCents);
        after.put("status", status);
        after.put("externalRefundNo", null);
        append("REFUND_ACCEPTED", refundNo, after);
    }

    /** 日对账差异审计：期望/实际/差额。 */
    public void reconcileDiff(String batchNo, long expectedAmount, long actualAmount, long diffAmount) {
        Map<String, Object> after = new LinkedHashMap<>();
        after.put("batchNo", batchNo);
        after.put("expectedAmount", expectedAmount);
        after.put("actualAmount", actualAmount);
        after.put("diffAmount", diffAmount);
        append("RECONCILE_DIFF", batchNo, after);
    }

    private void append(String action, String targetNo, Map<String, Object> after) {
        try {
            auditLogWriter.append(SYSTEM_ACCOUNT, SYSTEM_ROLE, action, targetNo, null,
                    objectMapper.writeValueAsString(after), null);
        } catch (JsonProcessingException ex) {
            log.warn("审计载荷序列化失败 action={} target={}", action, targetNo, ex);
        } catch (RuntimeException ex) {
            log.warn("审计写入失败（不阻断资金主流程）action={} target={}", action, targetNo, ex);
        }
    }
}
