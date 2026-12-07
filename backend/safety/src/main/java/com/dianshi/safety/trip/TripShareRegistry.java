package com.dianshi.safety.trip;

import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

import org.springframework.stereotype.Component;

/**
 * 行程共享状态（内存，T080/T083）：教师端开启后家长端可查看预计到达时间。
 */
@Component
public class TripShareRegistry implements TripSharePort {

    private final Set<String> enabledLessons = ConcurrentHashMap.newKeySet();

    public void setEnabled(String lessonNo, boolean enabled) {
        if (enabled) {
            enabledLessons.add(lessonNo);
        } else {
            enabledLessons.remove(lessonNo);
        }
    }

    @Override
    public boolean isEnabled(String lessonNo) {
        return enabledLessons.contains(lessonNo);
    }
}
