package com.dianshi.bootstrap.adapters;

import com.dianshi.common.export.ExportSlice;
import com.dianshi.demand.export.ProfileExportController;
import com.dianshi.ops.export.DomainExportPort;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * 适配 ops 导出端口的 demand 档案切片（T091）。
 */
@Component("profileExportPort")
public class DemandProfileExportAdapter implements DomainExportPort {

    private final ProfileExportController controller;
    private final String internalToken;

    public DemandProfileExportAdapter(
            ProfileExportController controller,
            @Value("${dianshi.export.internal-token:internal-dev-token}") String internalToken) {
        this.controller = controller;
        this.internalToken = internalToken;
    }

    @Override
    public ExportSlice export(String subjectNo, String subjectType) {
        return controller.exportProfiles(subjectNo, subjectType, internalToken);
    }
}
