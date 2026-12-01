package com.dianshi.catalog.profile;

import java.util.List;
import java.util.Map;

/**
 * 档案编辑指令。availability 形如 {@code [{dayOfWeek, startTime, endTime}]}。
 */
public record ProfileUpdateCommand(
        List<String> styleTags,
        List<Map<String, Object>> availability,
        Long unitPrice,
        Boolean onlineEnabled,
        Integer radiusM) {
}
