package com.dianshi.catalog.credential;

import java.io.IOException;
import java.time.LocalDate;

import com.dianshi.common.audit.AuditContext;
import com.dianshi.common.error.ApiResult;
import com.dianshi.common.error.BusinessException;
import com.dianshi.common.error.ErrorCode;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

/**
 * 资质材料上传端点（002 移动端 T046，FR-110「现场拍照上传」）。
 *
 * <p>{@link CredentialService#upload} 早已实现落盘与 {@code credential} 表写入，但全仓无控制器暴露；
 * 本类补齐服务端入口，核验口径不变（type 白名单、文件非空、教师档案强前置）。</p>
 */
@RestController
public class CredentialController {

    private final CredentialService credentialService;

    public CredentialController(CredentialService credentialService) {
        this.credentialService = credentialService;
    }

    /**
     * 上传一份资质材料（multipart）。
     *
     * @param type      TEACHER_QUALIFICATION / PROFESSIONAL / DEGREE
     * @param certNo    证书编号
     * @param issuedAt  发证日期（可空）
     * @param expireAt  到期日期（可空）
     * @param file      现场拍照或相册选择的图片/PDF
     */
    @PostMapping("/v1/teacher/credentials")
    @ResponseStatus(HttpStatus.CREATED)
    public ApiResult<CredentialUpload> upload(
            @RequestParam String type,
            @RequestParam(required = false) String certNo,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate issuedAt,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate expireAt,
            @RequestPart("file") MultipartFile file) {
        if (file == null || file.isEmpty()) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "材料文件不能为空");
        }
        byte[] bytes;
        try {
            bytes = file.getBytes();
        } catch (IOException ex) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "材料文件读取失败", ex);
        }
        return ApiResult.ok(credentialService.upload(currentAccountId(), type, certNo, issuedAt, expireAt, bytes));
    }

    private long currentAccountId() {
        Long accountId = AuditContext.actorAccountId();
        if (accountId == null) {
            throw new BusinessException(ErrorCode.UNAUTHORIZED, "未认证或登录已过期");
        }
        return accountId;
    }
}
