package com.dianshi.catalog.credential;

import java.time.Instant;
import java.time.LocalDate;

/**
 * 资质材料元数据（表 credential）。channel 为核验渠道（M1 固定 MANUAL），
 * verifiedAt 为 null 表示尚未核验。
 */
public record CredentialRecord(
        String credentialNo,
        String teacherNo,
        String type,
        String certNo,
        LocalDate issuedAt,
        LocalDate expireAt,
        String channel,
        Instant verifiedAt,
        String fileRef,
        String status) {
}
