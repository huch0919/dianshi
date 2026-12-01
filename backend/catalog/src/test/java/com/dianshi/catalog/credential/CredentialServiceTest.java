package com.dianshi.catalog.credential;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;

import com.dianshi.catalog.domain.Teacher;
import com.dianshi.catalog.domain.TeacherRepository;
import com.dianshi.common.error.BusinessException;
import com.dianshi.common.error.ErrorCode;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.ArgumentCaptor;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * T020：资质材料上传验收——文件真实落盘、元数据三字段（channel/verifiedAt/expireAt）必在 JSON 中、
 * credentialNo 唯一生成。
 */
class CredentialServiceTest {

    private static final long ACCOUNT_ID = 1001L;

    @TempDir
    Path tempDir;

    private TeacherRepository teacherRepository;
    private CredentialRepository credentialRepository;
    private CredentialService service;

    @BeforeEach
    void setUp() {
        teacherRepository = mock(TeacherRepository.class);
        credentialRepository = mock(CredentialRepository.class);
        service = new CredentialService(credentialRepository, teacherRepository, tempDir.toString());
        when(teacherRepository.findByAccountId(ACCOUNT_ID)).thenReturn(Optional.of(teacher("T1")));
    }

    @Test
    void uploadWritesFileToDiskAndReturnsMetadata() throws Exception {
        byte[] jpeg = new byte[]{(byte) 0xFF, (byte) 0xD8, (byte) 0xFF, (byte) 0xE0, 1, 2, 3, 4};
        LocalDate issuedAt = LocalDate.of(2025, 1, 1);
        LocalDate expireAt = LocalDate.of(2027, 6, 30);

        CredentialUpload upload = service.upload(ACCOUNT_ID, "TEACHER_QUALIFICATION", "CERT-NO-1",
                issuedAt, expireAt, jpeg);

        assertThat(upload.credentialNo()).startsWith("CR").isNotBlank();
        assertThat(upload.channel()).isEqualTo("MANUAL");
        assertThat(upload.verifiedAt()).isNull();
        assertThat(upload.expireAt()).isEqualTo(expireAt);
        assertThat(upload.fileRef()).isEqualTo("uploads/T1/" + upload.credentialNo() + ".jpg");

        Path written = tempDir.resolve(upload.fileRef());
        assertThat(written).exists();
        assertThat(Files.readAllBytes(written)).isEqualTo(jpeg);

        ArgumentCaptor<CredentialRecord> captor = ArgumentCaptor.forClass(CredentialRecord.class);
        verify(credentialRepository).insert(captor.capture());
        CredentialRecord saved = captor.getValue();
        assertThat(saved.credentialNo()).isEqualTo(upload.credentialNo());
        assertThat(saved.teacherNo()).isEqualTo("T1");
        assertThat(saved.type()).isEqualTo("TEACHER_QUALIFICATION");
        assertThat(saved.certNo()).isEqualTo("CERT-NO-1");
        assertThat(saved.channel()).isEqualTo("MANUAL");
        assertThat(saved.verifiedAt()).isNull();
        assertThat(saved.fileRef()).isEqualTo(upload.fileRef());
        assertThat(saved.status()).isEqualTo("SUBMITTED");
    }

    @Test
    void metadataJsonAlwaysContainsChannelVerifiedAtExpireAtKeys() throws Exception {
        // 模拟 platform-bootstrap 的全局 non_null 序列化配置，verifiedAt=null 时三个 key 仍必须出现
        ObjectMapper nonNullMapper = new ObjectMapper()
                .registerModule(new JavaTimeModule())
                .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS)
                .setSerializationInclusion(JsonInclude.Include.NON_NULL);

        CredentialUpload upload = service.upload(ACCOUNT_ID, "DEGREE", "CERT-NO-2",
                LocalDate.of(2022, 7, 1), LocalDate.of(2026, 12, 31), pdfBytes());
        JsonNode json = nonNullMapper.readTree(nonNullMapper.writeValueAsString(upload));

        assertThat(json.has("channel")).isTrue();
        assertThat(json.has("verifiedAt")).isTrue();
        assertThat(json.has("expireAt")).isTrue();
        assertThat(json.get("channel").asText()).isEqualTo("MANUAL");
        assertThat(json.get("verifiedAt").isNull()).isTrue();
        assertThat(json.get("expireAt").asText()).isEqualTo("2026-12-31");
        assertThat(json.hasNonNull("credentialNo")).isTrue();
    }

    @Test
    void credentialNumbersAreUniqueAcrossUploads() {
        CredentialUpload first = service.upload(ACCOUNT_ID, "TEACHER_QUALIFICATION", "C1",
                LocalDate.of(2025, 1, 1), LocalDate.of(2027, 6, 30), pdfBytes());
        CredentialUpload second = service.upload(ACCOUNT_ID, "PROFESSIONAL", "C2",
                LocalDate.of(2024, 3, 1), LocalDate.of(2028, 6, 30), pdfBytes());

        assertThat(first.credentialNo()).isNotEqualTo(second.credentialNo());
        assertThat(first.fileRef()).isNotEqualTo(second.fileRef());
    }

    @Test
    void fileExtensionIsGuessedFromMagicBytes() {
        assertThat(CredentialService.guessExtension(new byte[]{(byte) 0xFF, (byte) 0xD8, 1})).isEqualTo("jpg");
        assertThat(CredentialService.guessExtension(
                new byte[]{(byte) 0x89, 'P', 'N', 'G', 0x0D, 0x0A})).isEqualTo("png");
        assertThat(CredentialService.guessExtension(pdfBytes())).isEqualTo("pdf");
        assertThat(CredentialService.guessExtension(new byte[]{1, 2, 3, 4, 5})).isEqualTo("bin");
    }

    @Test
    void unknownAccountOrInvalidInputIsRejected() {
        when(teacherRepository.findByAccountId(2002L)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> service.upload(2002L, "DEGREE", null, null, null, pdfBytes()))
                .isInstanceOfSatisfying(BusinessException.class,
                        ex -> assertThat(ex.errorCode()).isEqualTo(ErrorCode.NOT_FOUND));

        assertThatThrownBy(() -> service.upload(ACCOUNT_ID, "PASSPORT", null, null, null, pdfBytes()))
                .isInstanceOfSatisfying(BusinessException.class,
                        ex -> assertThat(ex.errorCode()).isEqualTo(ErrorCode.BAD_REQUEST));
        assertThatThrownBy(() -> service.upload(ACCOUNT_ID, "DEGREE", null, null, null, new byte[0]))
                .isInstanceOfSatisfying(BusinessException.class,
                        ex -> assertThat(ex.errorCode()).isEqualTo(ErrorCode.BAD_REQUEST));
    }

    private static byte[] pdfBytes() {
        return "%PDF-1.7\n%mock".getBytes(java.nio.charset.StandardCharsets.US_ASCII);
    }

    private static Teacher teacher(String teacherNo) {
        return new Teacher(teacherNo, ACCOUNT_ID, "材料老师", "PERSON-REF-1001",
                List.of(), "PRIMARY", List.of(), 5, Teacher.VerifyStatus.PENDING, null, null, 8000L,
                false, null, null, null, 600, "T1", List.of(), "ACTIVE", 0);
    }
}
