package com.dianshi.ops.export;

import java.util.LinkedHashMap;
import java.util.Map;

import com.dianshi.common.audit.AuditContext;
import com.dianshi.common.error.ApiResult;
import com.dianshi.common.error.BusinessException;
import com.dianshi.common.error.ErrorCode;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * 教师全量导出接口（契约 POST /v1/teacher/export，202；T090）：
 * 创建导出任务并返回 24 小时下载凭证对应任务；下载接口校验凭证与有效期。
 */
@RestController("opsTeacherExportController")
public class TeacherExportController {

    private final TeacherExportOrchestrator orchestrator;
    private final CurrentTeacherPort currentTeacherPort;

    public TeacherExportController(TeacherExportOrchestrator orchestrator,
                                   CurrentTeacherPort currentTeacherPort) {
        this.orchestrator = orchestrator;
        this.currentTeacherPort = currentTeacherPort;
    }

    /** 创建导出任务（同步生成文件，状态 DONE）。 */
    @PostMapping("/v1/teacher/export")
    @ResponseStatus(HttpStatus.ACCEPTED)
    public ApiResult<Map<String, Object>> export() {
        Long accountId = AuditContext.actorAccountId();
        if (accountId == null) {
            throw new BusinessException(ErrorCode.UNAUTHORIZED, "未认证或登录已过期");
        }
        String teacherNo = currentTeacherPort.teacherNoOf(accountId)
                .orElseThrow(() -> new BusinessException(ErrorCode.FORBIDDEN, "当前账号不是教师"));
        ExportTask task = orchestrator.export(teacherNo);
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("taskNo", task.taskNo());
        body.put("status", task.status());
        body.put("expiresAt", task.expiresAt());
        body.put("includes", task.includes());
        body.put("downloadToken", task.downloadToken());
        return ApiResult.ok(body);
    }

    /** 下载导出文件（凭证 24 小时内有效）。 */
    @GetMapping("/v1/teacher/export/{taskNo}/download")
    public ResponseEntity<byte[]> download(@PathVariable String taskNo,
                                           @RequestParam String token) {
        byte[] content = orchestrator.download(taskNo, token);
        return ResponseEntity.ok()
                .header("Content-Type", "application/json")
                .header("Content-Disposition", "attachment; filename=\"" + taskNo + ".json\"")
                .body(content);
    }
}
