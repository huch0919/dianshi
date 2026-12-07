package com.dianshi.safety.web;

import com.dianshi.common.error.ApiResult;
import com.dianshi.safety.sos.SosRecord;
import com.dianshi.safety.sos.SosService;
import com.dianshi.safety.trip.CheckinResult;
import com.dianshi.safety.trip.CheckinService;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * 线下安全接口（契约 T073/T080/T081）：
 * 到课打卡（200 CheckinResult）与一键求助（202 SosRecord）。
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

    /** 一键求助（同步双通道通知，5 分钟内合并）。 */
    @PostMapping("/v1/teacher/safety/sos")
    @ResponseStatus(HttpStatus.ACCEPTED)
    public ApiResult<SosRecord> sos(@RequestBody SosCommand command) {
        return ApiResult.ok(sosService.trigger(command.lessonNo(), command.latitude(), command.longitude()));
    }

    /** 打卡请求体。 */
    public record CheckinCommand(Double latitude, Double longitude, Boolean firstVisit) {
    }

    /** 求助请求体。 */
    public record SosCommand(String lessonNo, Double latitude, Double longitude) {
    }
}
