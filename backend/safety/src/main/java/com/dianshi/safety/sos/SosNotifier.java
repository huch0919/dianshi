package com.dianshi.safety.sos;

import java.time.Instant;

/**
 * 求助双通道通知端口（T081）：家长端与运营端。
 * <p>
 * 生产实现经本地消息表投递到 notify 主题（家长端与运营端各自消费），
 * 测试可注入内存实现验证「两条通道均被调用」。
 */
public interface SosNotifier {

    /** 同时向家长端与运营端发出求助通知，返回各通道是否成功；坐标可为 null（未授权定位）。 */
    Notification notify(String sosNo, String lessonNo, Instant triggeredAt, Double latitude, Double longitude);

    /** 双通道结果。 */
    record Notification(boolean guardian, boolean ops) {
    }
}
