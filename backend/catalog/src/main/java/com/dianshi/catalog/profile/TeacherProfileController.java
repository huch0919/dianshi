package com.dianshi.catalog.profile;

import com.dianshi.common.audit.AuditContext;
import com.dianshi.common.error.ApiResult;
import com.dianshi.common.error.BusinessException;
import com.dianshi.common.error.ErrorCode;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 教师端档案查看/编辑（/v1/teacher/** 由 AuthInterceptor 强制 TEACHER 角色）。
 * 当前账号取自 {@link AuditContext}——AuthInterceptor 已把 principal 写入，
 * 由此避免 catalog 对 identity 模块的编译期依赖。
 */
@RestController
@RequestMapping("/v1/teacher/profile")
public class TeacherProfileController {

    private final ProfileUpdateService profileUpdateService;

    public TeacherProfileController(ProfileUpdateService profileUpdateService) {
        this.profileUpdateService = profileUpdateService;
    }

    @GetMapping
    public ApiResult<TeacherProfileView> getProfile() {
        return ApiResult.ok(profileUpdateService.get(currentAccountId()));
    }

    @PutMapping
    public ApiResult<TeacherProfileView> updateProfile(@RequestBody ProfileUpdateCommand cmd) {
        return ApiResult.ok(profileUpdateService.update(currentAccountId(), cmd));
    }

    private long currentAccountId() {
        Long accountId = AuditContext.actorAccountId();
        if (accountId == null) {
            throw new BusinessException(ErrorCode.UNAUTHORIZED, "未认证或登录已过期");
        }
        return accountId;
    }
}
