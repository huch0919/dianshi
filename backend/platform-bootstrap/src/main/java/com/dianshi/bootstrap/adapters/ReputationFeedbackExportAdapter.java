package com.dianshi.bootstrap.adapters;

import java.util.List;
import java.util.Map;

import com.dianshi.common.export.ExportSlice;
import com.dianshi.ops.export.DomainExportPort;
import com.dianshi.reputation.export.FeedbackExportController;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * 适配 ops 导出端口的 reputation 评价切片（T090）。
 */
@Component("feedbackExportPort")
public class ReputationFeedbackExportAdapter implements DomainExportPort {

    private final FeedbackExportController controller;
    private final String internalToken;

    public ReputationFeedbackExportAdapter(
            FeedbackExportController controller,
            @Value("${dianshi.export.internal-token:internal-dev-token}") String internalToken) {
        this.controller = controller;
        this.internalToken = internalToken;
    }

    @Override
    public ExportSlice export(String subjectNo, String subjectType) {
        ExportSlice slice = controller.exportFeedback(subjectNo, subjectType, internalToken);
        List<Map<String, Object>> rows = slice.rows().stream()
                .filter(row -> "REVIEW".equals(row.get("recordType")))
                .toList();
        return ExportSlice.of(slice.domain(), slice.subjectNo(), rows);
    }
}
