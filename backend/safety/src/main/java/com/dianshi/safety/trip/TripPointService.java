package com.dianshi.safety.trip;

import java.time.Duration;
import java.time.Instant;
import java.util.Optional;
import java.util.Set;

import com.dianshi.common.error.BusinessException;
import com.dianshi.common.error.ErrorCode;
import org.springframework.stereotype.Service;

/**
 * 节点式行程位置点用例（002 移动端 T062，FR-117/FR-119）。
 *
 * <p>约束：</p>
 * <ul>
 *   <li>写入仅限该课次教师本人（非本人 403）；</li>
 *   <li>{@code point_type} 枚举白名单、{@code source} 仅 DEVICE/MANUAL_CONFIRM；</li>
 *   <li>{@code recorded_at} 必须落在课次预约时段 ±2h 内，越界拒绝（防批量回填历史轨迹）；</li>
 *   <li>读取仅限该课次所属学生的监护人与运营（最小暴露）。</li>
 * </ul>
 */
@Service
public class TripPointService {

    /** 允许回填的时间窗（课次预约时段前后各 2 小时）。 */
    static final Duration RECORD_WINDOW = Duration.ofHours(2);

    private static final Set<String> ALLOWED_TYPES =
            Set.of(TripPoint.TYPE_DEPART, TripPoint.TYPE_ARRIVE, TripPoint.TYPE_MANUAL);
    private static final Set<String> ALLOWED_SOURCES =
            Set.of(TripPoint.SOURCE_DEVICE, TripPoint.SOURCE_MANUAL_CONFIRM);

    private final TripPointRepository tripPointRepository;
    private final LessonAccessPort lessonAccessPort;
    private final TripSharePort tripSharePort;

    public TripPointService(TripPointRepository tripPointRepository,
                            LessonAccessPort lessonAccessPort,
                            TripSharePort tripSharePort) {
        this.tripPointRepository = tripPointRepository;
        this.lessonAccessPort = lessonAccessPort;
        this.tripSharePort = tripSharePort;
    }

    /**
     * 教师上报一个位置点。
     *
     * @param requesterAccountId 当前登录账号（由 JWT 解析）
     */
    public TripPoint record(String lessonNo, long requesterAccountId, PointCommand command) {
        LessonAccessPort.LessonAccess lesson = requireLesson(lessonNo);
        if (lesson.teacherAccountId() != requesterAccountId) {
            throw new BusinessException(ErrorCode.FORBIDDEN, "只能上报本人课次的行程位置");
        }
        if (command == null || command.pointType() == null || !ALLOWED_TYPES.contains(command.pointType())) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "pointType 必须为 DEPART/ARRIVE/MANUAL");
        }
        if (command.latitude() == null || command.longitude() == null) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "位置点必须包含经纬度");
        }
        String source = command.source() == null ? TripPoint.SOURCE_DEVICE : command.source();
        if (!ALLOWED_SOURCES.contains(source)) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "source 必须为 DEVICE/MANUAL_CONFIRM");
        }
        Instant recordedAt = command.recordedAt() == null ? Instant.now() : command.recordedAt();
        Instant earliest = lesson.scheduledStart().minus(RECORD_WINDOW);
        Instant latest = lesson.scheduledEnd().plus(RECORD_WINDOW);
        if (recordedAt.isBefore(earliest) || recordedAt.isAfter(latest)) {
            throw new BusinessException(ErrorCode.BAD_REQUEST,
                    "采集时间必须落在课次预约时段前后 2 小时内，拒绝批量回填历史轨迹");
        }

        TripPoint point = new TripPoint(null, TripPointRepository.nextPointNo(), lessonNo,
                command.pointType(), command.latitude(), command.longitude(),
                command.accuracyM(), source, recordedAt, Instant.now());
        long id = tripPointRepository.insert(point);
        return new TripPoint(id, point.pointNo(), point.lessonNo(), point.pointType(),
                point.latitude(), point.longitude(), point.accuracyM(), point.source(),
                point.recordedAt(), point.createdAt());
    }

    /** 家长查看课次行程状态；非本课次监护人 403。 */
    public TripStatus statusForGuardian(String lessonNo, long guardianAccountId) {
        LessonAccessPort.LessonAccess lesson = requireLesson(lessonNo);
        if (lesson.guardianAccountId() != guardianAccountId) {
            throw new BusinessException(ErrorCode.FORBIDDEN, "仅该课次所属学生的监护人可查看行程");
        }
        return status(lessonNo);
    }

    /** 运营查看课次行程状态（不做监护人校验）。 */
    public TripStatus statusForOps(String lessonNo) {
        requireLesson(lessonNo);
        return status(lessonNo);
    }

    private TripStatus status(String lessonNo) {
        boolean shared = tripSharePort.isEnabled(lessonNo);
        // 坐标已被保留期清理的点视为「无有效位置」，不向家长展示过期位置（US4-AC2）
        Optional<TripPoint> latest = tripPointRepository.findLatestByLesson(lessonNo)
                .filter(point -> point.latitude() != null && point.longitude() != null);
        return new TripStatus(lessonNo, shared, null, latest.orElse(null),
                latest.map(TripPoint::recordedAt).orElse(null));
    }

    private LessonAccessPort.LessonAccess requireLesson(String lessonNo) {
        if (lessonNo == null || lessonNo.isBlank()) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "缺少课次编号");
        }
        return lessonAccessPort.findByLessonNo(lessonNo)
                .orElseThrow(() -> new BusinessException(ErrorCode.NOT_FOUND, "课次不存在：" + lessonNo));
    }

    /** 位置点上报命令（契约 TripPointCreate）。 */
    public record PointCommand(String pointType, Double latitude, Double longitude,
                               Integer accuracyM, String source, Instant recordedAt) {
    }

    /**
     * 行程状态（契约 TripStatus，字段与 Web 端 parentApi.ts 对齐）。
     * {@code etaMinutes} 沿用基线 ETA 口径，当前未建模来源时返回 null（前端显示「未知」）。
     */
    public record TripStatus(String lessonNo, boolean tripShared, Integer etaMinutes,
                             TripPoint lastPoint, Instant updatedAt) {
    }
}
