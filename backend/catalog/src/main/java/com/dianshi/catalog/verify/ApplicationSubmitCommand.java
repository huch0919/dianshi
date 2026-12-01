package com.dianshi.catalog.verify;

import java.util.List;
import java.util.Map;

/**
 * 入驻提交指令。certificates 为资质材料数组，
 * 每项形如 {@code {type, certNo, issuedAt, expireAt}}（expireAt 供审核通过时计算资质到期日）。
 */
public record ApplicationSubmitCommand(
        String realNameRef,
        List<Map<String, Object>> certificates,
        String education,
        Integer teachYears) {
}
