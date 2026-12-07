package com.dianshi.bootstrap.adapters;

import java.util.List;
import java.util.Map;

import com.dianshi.catalog.export.TeacherExportController;
import com.dianshi.common.export.ExportSlice;
import com.dianshi.ops.export.DomainExportPort;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * 适配 ops 导出端口的 catalog 资质切片（T090）：只保留资质明细，不带教师档案与跨域数据。
 */
@Component("credentialExportPort")
public class CatalogCredentialExportAdapter implements DomainExportPort {

    private final TeacherExportController controller;
    private final String internalToken;

    public CatalogCredentialExportAdapter(
            TeacherExportController controller,
            @Value("${dianshi.export.internal-token:internal-dev-token}") String internalToken) {
        this.controller = controller;
        this.internalToken = internalToken;
    }

    @Override
    public ExportSlice export(String subjectNo, String subjectType) {
        ExportSlice slice = controller.exportTeacher(subjectNo, subjectType, internalToken);
        List<Map<String, Object>> rows = slice.rows().stream()
                .filter(row -> "CREDENTIAL".equals(row.get("recordType")))
                .toList();
        return ExportSlice.of(slice.domain(), slice.subjectNo(), rows);
    }
}
