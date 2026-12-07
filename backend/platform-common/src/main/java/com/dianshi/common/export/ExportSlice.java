package com.dianshi.common.export;

import java.time.Instant;
import java.util.List;
import java.util.Map;

/**
 * 域内只读导出信封（internal-export-api.yaml 的 {@code ExportSlice}）。
 * <p>
 * 各业务域只返回本域数据；未成年人裁剪由本域完成并填入 {@code minorMasked}/{@code blockedFields}，
 * ops 导出编排不再二次判断。
 *
 * @param domain        导出域 identity/demand/catalog/booking/reputation
 * @param subjectNo     请求主体编号（与请求路径一致）
 * @param generatedAt   生成时间（UTC）
 * @param rowCount      行数
 * @param minorMasked   是否因未成年人保护做过裁剪
 * @param blockedFields 被裁剪的字段名
 * @param rows          本域扁平行
 */
public record ExportSlice(
        String domain,
        String subjectNo,
        Instant generatedAt,
        int rowCount,
        boolean minorMasked,
        List<String> blockedFields,
        List<Map<String, Object>> rows) {

    /** 无裁剪切片。 */
    public static ExportSlice of(String domain, String subjectNo, List<Map<String, Object>> rows) {
        List<Map<String, Object>> copy = List.copyOf(rows);
        return new ExportSlice(domain, subjectNo, Instant.now(), copy.size(),
                false, List.of(), copy);
    }

    /** 按未成年人保护裁剪后的切片：{@code minorMasked} 恒为 true。 */
    public static ExportSlice minorMasked(String domain, String subjectNo,
                                          List<Map<String, Object>> rows, List<String> blockedFields) {
        List<Map<String, Object>> copy = List.copyOf(rows);
        return new ExportSlice(domain, subjectNo, Instant.now(), copy.size(),
                true, List.copyOf(blockedFields), copy);
    }
}
