package com.dianshi.ops.setting;

import java.util.List;

import com.dianshi.common.audit.AuditContext;
import com.dianshi.common.audit.AuditLogWriter;
import com.dianshi.common.error.ApiResult;
import com.dianshi.common.error.BusinessException;
import com.dianshi.common.error.ErrorCode;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 运营端科目入口可见性开关（T074，R2 被拒兜底）。
 *
 * <p>按「科目 × 学段 × 地区」写入/覆盖规则，家长端读取后不渲染被隐藏的科目入口；
 * 所有变更写 {@code audit_log}（action=SUBJECT_VISIBILITY_UPDATE）以便追溯。</p>
 */
@RestController
@RequestMapping("/v1/ops/subject-visibility")
public class SubjectVisibilityAdminController {

    private final SubjectVisibilityAdminPort port;
    private final AuditLogWriter auditLogWriter;

    public SubjectVisibilityAdminController(SubjectVisibilityAdminPort port,
                                            AuditLogWriter auditLogWriter) {
        this.port = port;
        this.auditLogWriter = auditLogWriter;
    }

    @GetMapping
    public ApiResult<List<SubjectVisibilityAdminPort.Rule>> list() {
        return ApiResult.ok(port.list());
    }

    @PutMapping
    public ApiResult<SubjectVisibilityAdminPort.Rule> update(@RequestBody UpdateCommand command) {
        Long actor = AuditContext.actorAccountId();
        if (actor == null) {
            throw new BusinessException(ErrorCode.UNAUTHORIZED, "未认证或登录已过期");
        }
        SubjectVisibilityAdminPort.Rule rule = port.update(
                command.subjectCode(), command.gradeBand(), command.region(),
                Boolean.TRUE.equals(command.visible()));
        String scope = (command.gradeBand() == null || command.gradeBand().isBlank() ? "*" : command.gradeBand())
                + "/" + (command.region() == null || command.region().isBlank() ? "*" : command.region());
        auditLogWriter.append(actor, AuditContext.actorRole(), "SUBJECT_VISIBILITY_UPDATE",
                rule.subjectCode() + "@" + scope, null,
                "{\"visible\":" + rule.visible() + "}", null);
        return ApiResult.ok(rule);
    }

    /** 开关请求体：visible=false 表示隐藏该科目入口。 */
    public record UpdateCommand(String subjectCode, String gradeBand, String region, Boolean visible) {
    }
}
