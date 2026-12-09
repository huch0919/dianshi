package com.dianshi.safety.sos;

import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.Optional;
import java.util.concurrent.ThreadLocalRandom;

import org.springframework.stereotype.Service;

import com.dianshi.common.error.BusinessException;
import com.dianshi.common.error.ErrorCode;
import com.dianshi.safety.app.SafetyIdempotency;
import com.dianshi.safety.audit.SafetyAuditListener;
import com.dianshi.safety.domain.SafetyEvent;
import com.dianshi.safety.domain.SafetyEventRepository;

/**
 * 一键求助（T081，US8 场景 5、FR-034）。
 * <ul>
 *   <li>触发即落 {@code safety_event}（含 {@code triggeredAt} 与坐标），并写审计；</li>
 *   <li>同步调用 {@link SosNotifier} 向家长端与运营端双通道通知（10 秒内受理）；</li>
 *   <li>5 分钟内重复触发按 {@link SafetyIdempotency} 合并：复用原单号，不新增记录、不重复通知。</li>
 * </ul>
 */
@Service
public class SosService {

    private static final DateTimeFormatter STAMP =
            DateTimeFormatter.ofPattern("yyyyMMddHHmmss").withZone(ZoneOffset.UTC);

    private final SafetyIdempotency idempotency;
    private final SafetyEventRepository repository;
    private final SafetyAuditListener auditListener;
    private final SosNotifier notifier;

    public SosService(SafetyIdempotency idempotency,
                      SafetyEventRepository repository,
                      SafetyAuditListener auditListener,
                      SosNotifier notifier) {
        this.idempotency = idempotency;
        this.repository = repository;
        this.auditListener = auditListener;
        this.notifier = notifier;
    }

    /** 当前时间触发求助。 */
    public SosRecord trigger(String lessonNo, double latitude, double longitude) {
        return trigger(lessonNo, latitude, longitude, Instant.now());
    }

    /**
     * 触发求助（坐标可选，002 移动端 T069：家长/教师任一方一步可达）。
     *
     * <p>定位被拒绝时允许 latitude/longitude 为空，摘要如实说明「未提供定位坐标」，
     * 事件仍立即入运营队列（FR-118/SC-105），不因缺定位阻断求助。</p>
     */
    public SosRecord triggerOptionalLocation(String lessonNo, Double latitude, Double longitude) {
        String summary = latitude == null || longitude == null
                ? "一键求助：触发方未提供定位坐标（可能未授权定位）"
                : "一键求助：坐标已记录";
        return doTrigger(lessonNo, latitude, longitude, Instant.now(), summary);
    }

    /**
     * 触发求助。
     *
     * @param lessonNo  课次业务编号
     * @param latitude  触发纬度
     * @param longitude 触发经度
     * @param now       触发时间
     * @return 求助响应（含双通道通知结果）
     */
    public SosRecord trigger(String lessonNo, double latitude, double longitude, Instant now) {
        return doTrigger(lessonNo, latitude, longitude, now, "一键求助：教师触发，坐标已记录");
    }

    private SosRecord doTrigger(String lessonNo, Double latitude, Double longitude,
                                Instant now, String summary) {
        if (lessonNo == null || lessonNo.isBlank()) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "缺少课次编号");
        }
        Optional<SafetyEvent> latest = repository.findLatestByLesson(lessonNo, SafetyEvent.EventType.SOS);
        SafetyIdempotency.Decision decision = idempotency.decide(
                latest.map(SafetyEvent::sosNo).orElse(null),
                latest.map(SafetyEvent::triggeredAt).orElse(null),
                now);
        if (decision == SafetyIdempotency.Decision.MERGE) {
            SafetyEvent existing = latest.orElseThrow();
            return new SosRecord(existing.sosNo(), existing.triggeredAt(), true, true);
        }

        SafetyEvent saved = repository.save(new SafetyEvent(
                null,
                nextSosNo(),
                lessonNo,
                SafetyEvent.EventType.SOS,
                SafetyEvent.Status.NOTIFIED,
                summary,
                latitude,
                longitude,
                now));
        auditListener.sosTriggered(saved);

        SosNotifier.Notification notification =
                notifier.notify(saved.sosNo(), lessonNo, now, latitude, longitude);
        return new SosRecord(saved.sosNo(), saved.triggeredAt(),
                notification.guardian(), notification.ops());
    }

    private static String nextSosNo() {
        return "SOS" + STAMP.format(Instant.now()) + ThreadLocalRandom.current().nextInt(1000, 9999);
    }
}
