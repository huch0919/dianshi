package com.dianshi.identity.pii;

import java.time.Instant;

/**
 * pii_person 表记录（密文形态）。业务表只保存 person_ref 引用，
 * 明文仅在本库以 AES-256-GCM 密文存在，解密视图见 {@code PiiPersonRepository.PiiPersonDecrypted}。
 */
public record PiiPersonRecord(
        String personRef,
        byte[] realNameEnc,
        byte[] idCardEnc,
        byte[] phoneEnc,
        byte[] addressEnc,
        int keyVersion,
        boolean minorFlag,
        Instant createdAt) {
}
