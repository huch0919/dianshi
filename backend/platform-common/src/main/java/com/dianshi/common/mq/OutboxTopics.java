package com.dianshi.common.mq;

/**
 * 主题路由：三个主题与事件前缀的固定映射。
 */
public final class OutboxTopics {

    public static final String LESSON_CONFIRMED = "lesson-confirmed";
    public static final String SETTLEMENT = "settlement";
    public static final String NOTIFY = "notify";

    private OutboxTopics() {
    }

    public static String topicOf(String eventType) {
        if (eventType.startsWith("LESSON_")) {
            return LESSON_CONFIRMED;
        }
        if (eventType.startsWith("SETTLE") || eventType.startsWith("REFUND")) {
            return SETTLEMENT;
        }
        return NOTIFY;
    }
}
