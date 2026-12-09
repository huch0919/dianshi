package com.dianshi.safety.web;

import java.time.Instant;

import com.dianshi.common.audit.AuditContext;
import com.dianshi.common.error.ApiResult;
import com.dianshi.common.error.BusinessException;
import com.dianshi.common.error.ErrorCode;
import com.dianshi.safety.trip.TripPoint;
import com.dianshi.safety.trip.TripPointService;
import com.dianshi.safety.trip.TripShareService;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * 行程端点（002 移动端 T064，FR-117）。
 *
 * <p>路径与响应严格对齐 Web 端既有约定：{@code teacherApi.setTripShare}
 * （{@code POST /v1/teacher/safety/trip-share}）与 {@code parentApi.getTripStatus}
 * （{@code GET /v1/parent/lessons/{lessonNo}/trip}，字段 TripStatus）。</p>
 */
@RestController
public class TripController {

    private final TripShareService tripShareService;
    private final TripPointService tripPointService;

    public TripController(TripShareService tripShareService, TripPointService tripPointService) {
        this.tripShareService = tripShareService;
        this.tripPointService = tripPointService;
    }

    /** 教师开启/关闭本人课次的行程共享。 */
    @PostMapping("/v1/teacher/safety/trip-share")
    public ApiResult<TripShareService.ShareResult> share(@RequestBody TripShareCommand command) {
        if (command == null || command.lessonNo() == null || command.lessonNo().isBlank()) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "lessonNo 不能为空");
        }
        return ApiResult.ok(tripShareService.toggle(command.lessonNo(), currentAccountId(),
                Boolean.TRUE.equals(command.enabled())));
    }

    /** 教师上报节点式位置点（DEPART/ARRIVE/MANUAL）。 */
    @PostMapping("/v1/teacher/lessons/{lessonNo}/trip-points")
    @ResponseStatus(HttpStatus.CREATED)
    public ApiResult<TripPoint> recordPoint(@PathVariable String lessonNo,
                                            @RequestBody TripPointCommand command) {
        TripPointService.PointCommand point = new TripPointService.PointCommand(
                command.pointType(), command.latitude(), command.longitude(),
                command.accuracyM(), command.source(), command.recordedAt());
        return ApiResult.ok(tripPointService.record(lessonNo, currentAccountId(), point));
    }

    /** 家长查看课次行程状态（仅该课次所属学生的监护人）。 */
    @GetMapping("/v1/parent/lessons/{lessonNo}/trip")
    public ApiResult<TripPointService.TripStatus> parentTrip(@PathVariable String lessonNo) {
        return ApiResult.ok(tripPointService.statusForGuardian(lessonNo, currentAccountId()));
    }

    private long currentAccountId() {
        Long accountId = AuditContext.actorAccountId();
        if (accountId == null) {
            throw new BusinessException(ErrorCode.UNAUTHORIZED, "未认证或登录已过期");
        }
        return accountId;
    }

    /** 行程共享开关请求体（与 teacherApi.setTripShare 一致）。 */
    public record TripShareCommand(String lessonNo, Boolean enabled) {
    }

    /** 位置点上报请求体（契约 TripPointCreate）。 */
    public record TripPointCommand(String pointType, Double latitude, Double longitude,
                                   Integer accuracyM, String source, Instant recordedAt) {
    }
}
