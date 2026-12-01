package com.dianshi.catalog.credential;

import java.time.Instant;
import java.time.LocalDate;

import com.fasterxml.jackson.annotation.JsonInclude;

/**
 * 资质材料上传结果。channel/verifiedAt/expireAt 三个字段必须在 JSON 中出现
 * （verifiedAt 为 null 表示未核验），故以 ALWAYS 覆盖全局 non_null 序列化配置。
 */
@JsonInclude(JsonInclude.Include.ALWAYS)
public record CredentialUpload(
        String credentialNo,
        String channel,
        Instant verifiedAt,
        LocalDate expireAt,
        String fileRef) {
}
