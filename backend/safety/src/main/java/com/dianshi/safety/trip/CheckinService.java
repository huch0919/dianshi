package com.dianshi.safety.trip;

import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.concurrent.ThreadLocalRandom;

import org.springframework.stereotype.Service;

import com.dianshi.common.error.BusinessException;
import com.dianshi.common.error.ErrorCode;
import com.dianshi.safety.domain.SafetyEvent;
import com.dianshi.safety.domain.SafetyEventRepository;

/**
 * 行程共享与定位打卡（T080，US8 场景 3/4、FR-033）。
 * <ul>
 *   <li><b>首访强制行程共享</b>：{@code firstVisit=true} 且未开启行程共享 → 拒绝打卡（409）；</li>
 *   <li><b>半径校验</b>：与教师授课基准点距离超过 {@code radius_m} → 拒绝打卡（契约 409）；</li>
 *   <li>打卡记录写入 {@code safety_event}（含时间与坐标），不可删除。</li>
 * </ul>
 */
@Service
public class CheckinService {

    private static final DateTimeFormatter STAMP =
            DateTimeFormatter.ofPattern("yyyyMMddHHmmss").withZone(ZoneOffset.UTC);
    private static final double EARTH_RADIUS_METERS = 6_371_000d;

    private final TripSharePort tripSharePort;
    private final TeacherLocationPort teacherLocationPort;
    private final SafetyEventRepository safetyEventRepository;
    private final LessonAccessPort lessonAccessPort;

    public CheckinService(TripSharePort tripSharePort,
                          TeacherLocationPort teacherLocationPort,
                          SafetyEventRepository safetyEventRepository,
                          LessonAccessPort lessonAccessPort) {
        this.tripSharePort = tripSharePort;
        this.teacherLocationPort = teacherLocationPort;
        this.safetyEventRepository = safetyEventRepository;
        this.lessonAccessPort = lessonAccessPort;
    }

    /** 打卡（当前时间）。 */
    public CheckinResult checkin(String lessonNo, double latitude, double longitude, boolean firstVisit) {
        return checkin(lessonNo, latitude, longitude, firstVisit, Instant.now());
    }

    /**
     * 打卡。
     *
     * @param lessonNo   课次业务编号
     * @param latitude   打卡纬度
     * @param longitude  打卡经度
     * @param firstVisit 是否首访（首访必须已开启行程共享）
     * @param now        打卡时间
     * @return 打卡结果（时间/距离/是否在半径内）
     */
    public CheckinResult checkin(String lessonNo, double latitude, double longitude,
                                 boolean firstVisit, Instant now) {
        if (lessonNo == null || lessonNo.isBlank()) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "缺少课次编号");
        }
        if (firstVisit && !tripSharePort.isEnabled(lessonNo)) {
            throw new BusinessException(ErrorCode.CONFLICT, "首访未开启行程共享，打卡被拒");
        }

        TeacherLocationPort.TeacherLocation teacher = teacherLocationPort.findByLessonNo(lessonNo)
                .orElseThrow(() -> new BusinessException(ErrorCode.NOT_FOUND,
                        "课次未找到教师授课基准点：" + lessonNo));
        int distance = (int) Math.round(haversineMeters(
                teacher.latitude(), teacher.longitude(), latitude, longitude));
        if (distance > teacher.radiusMeters()) {
            throw new BusinessException(ErrorCode.CONFLICT,
                    "超出授课半径：" + distance + " 米 > " + teacher.radiusMeters() + " 米，打卡被拒");
        }

        safetyEventRepository.save(new SafetyEvent(
                null,
                nextCheckinNo(),
                lessonNo,
                SafetyEvent.EventType.CHECKIN,
                SafetyEvent.Status.TRIGGERED,
                "到课打卡：距离 " + distance + " 米（半径 " + teacher.radiusMeters() + " 米）",
                latitude,
                longitude,
                now));

        return new CheckinResult(now, distance, true);
    }

    /**
     * 手动确认到课（002 移动端 T063，FR-112 降级路径）：定位不可用/被拒绝时使用。
     *
     * <p>显式以 {@code latitude/longitude = null} 与 {@code source=MANUAL_CONFIRM} 表达
     * 「无定位来源」，语义与既有强校验打卡区分开（不削弱半径校验），运营可一眼辨识数据来源。
     * 仍校验课次教师归属（非本人 403）。</p>
     */
    public ManualCheckinResult manualCheckIn(String lessonNo, long requesterAccountId) {
        LessonAccessPort.LessonAccess lesson = lessonAccessPort.findByLessonNo(lessonNo)
                .orElseThrow(() -> new BusinessException(ErrorCode.NOT_FOUND, "课次不存在：" + lessonNo));
        if (lesson.teacherAccountId() != requesterAccountId) {
            throw new BusinessException(ErrorCode.FORBIDDEN, "只能对本人课次执行手动确认到课");
        }
        Instant now = Instant.now();
        SafetyEvent saved = safetyEventRepository.save(new SafetyEvent(
                null,
                nextCheckinNo(),
                lessonNo,
                SafetyEvent.EventType.CHECKIN,
                SafetyEvent.Status.TRIGGERED,
                "手动确认到课（无定位来源）：教师端定位不可用，由教师本人确认已到达",
                null,
                null,
                now));
        return new ManualCheckinResult(saved.sosNo(), now, "MANUAL_CONFIRM", false);
    }

    /** 球面距离（米，haversine）。 */
    static double haversineMeters(double lat1, double lon1, double lat2, double lon2) {        double dLat = Math.toRadians(lat2 - lat1);
        double dLon = Math.toRadians(lon2 - lon1);
        double a = Math.sin(dLat / 2) * Math.sin(dLat / 2)
                + Math.cos(Math.toRadians(lat1)) * Math.cos(Math.toRadians(lat2))
                * Math.sin(dLon / 2) * Math.sin(dLon / 2);
        return 2 * EARTH_RADIUS_METERS * Math.asin(Math.sqrt(a));
    }

    private static String nextCheckinNo() {
        return "CK" + STAMP.format(Instant.now()) + ThreadLocalRandom.current().nextInt(1000, 9999);
    }
}
