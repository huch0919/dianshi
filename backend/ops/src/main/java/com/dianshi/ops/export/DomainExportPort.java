package com.dianshi.ops.export;

import com.dianshi.common.export.ExportSlice;

/**
 * 域内导出端口（T090/T091）：由 bootstrap 适配各域只读导出接口，ops 不跨域直查。
 */
public interface DomainExportPort {

    /** 导出指定主体的本域切片。 */
    ExportSlice export(String subjectNo, String subjectType);
}
