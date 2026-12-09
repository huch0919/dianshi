package com.dianshi.safety.web;

import com.dianshi.common.audit.AuditContext;
import com.dianshi.common.error.ApiResult;
import com.dianshi.common.error.BusinessException;
import com.dianshi.common.error.ErrorCode;
import com.dianshi.safety.sos.SosRecord;
import com.dianshi.safety.sos.SosService;
import com.dianshi.safety.trip.CheckinResult;
import com.dianshi.safety.trip.CheckinService;
import com.dianshi.safety.trip.ManualCheckinResult;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * 线下安全接口（契约 T073/T080/T081）：
 * 到课打卡（200 CheckinResult）、手动确认到课（201 ManualCheckinResult）与一键求助（202 SosRecord）。
 */
@RestController
public class SafetyController {

    private final CheckinService checkinService;
    private final SosService sosService;

    public SafetyController(CheckinService checkinService, SosService sosService) {
        this.checkinService = checkinService;
        this.sosService = sosService;
    }

    /** 到课打卡（首访未开启行程共享或缺坐标返回 409/422）。 */
    @PostMapping("/v1/teacher/lessons/{lessonNo}/checkin")
    public ApiResult<CheckinResult> checkin(@PathVariable String lessonNo,
                                            @RequestBody CheckinCommand command) {
        return ApiResult.ok(checkinService.checkin(lessonNo, command.latitude(), command.longitude(),
                Boolean.TRUE.equals(command.firstVisit())));
    }

    /**
     * 手动确认到课（002 移动端 T063，FR-112）：定位不可用时的降级路径，
     * 显式标记无定位来源，不削弱既有强校验打卡。
     */
    @PostMapping("/v1/teacher/lessons/{lessonNo}/checkin-manual")
    @ResponseStatus(HttpStatus.CREATED)
    public ApiResult<ManualCheckinResult> manualCheckin(@PathVariable String lessonNo) {
        return ApiResult.ok(checkinService.manualCheckIn(lessonNo, currentAccountId()));
    }

    /** 一键求助（教师，同步双通道通知，5 分钟内合并）。 */
    @PostMapping("/v1/teacher/safety/sos")
    @ResponseStatus(HttpStatus.ACCEPTED)
    public ApiResult<SosRecord> sos(@RequestBody SosCommand command) {
        return ApiResult.ok(sosService.trigger(command.lessonNo(), command.latitude(), command.longitude()));
    }

    /**
     * 一键求助（家长，002 移动端 T069/FR-118：任一方一步可达）。
     * 坐标可选：定位被拒绝时仍立即入运营队列，摘要如实标记无定位来源。
     */
    @PostMapping("/v1/parent/safety/sos")
    @ResponseStatus(HttpStatus.ACCEPTED)
    public ApiResult<SosRecord> guardianSos(@RequestBody SosCommand command) {
        if (command.lessonNo() == null || command.lessonNo().isBlank()) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "缺少课次编号");
        }
        return ApiResult.ok(sosService.triggerOptionalLocation(command.lessonNo(),
                command.latitude(), command.longitude()));
    }

    private long currentAccountId() {
        Long accountId = AuditContext.actorAccountId();
        if (accountId == null) {
            throw new BusinessException(ErrorCode.UNAUTHORIZED, "未认证或登录已过期");
        }
        return accountId;
    }

    /** 打卡请求体。 */
    public record CheckinCommand(Double latitude, Double longitude, Boolean firstVisit) {
    }

    /** 求助请求体（坐标可空——家长未授权定位时仍可求助）。 */
    public record SosCommand(String lessonNo, Double latitude, Double longitude) {
    }
}
