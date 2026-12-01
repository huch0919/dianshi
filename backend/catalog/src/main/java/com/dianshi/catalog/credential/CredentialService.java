package com.dianshi.catalog.credential;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.SecureRandom;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.Set;

import com.dianshi.catalog.domain.Teacher;
import com.dianshi.catalog.domain.TeacherRepository;
import com.dianshi.common.error.BusinessException;
import com.dianshi.common.error.ErrorCode;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

/**
 * 资质材料上传（M1 内存/本地存储简化）：
 * 文件落盘到 {@code {storage-root}/uploads/{teacherNo}/{credentialNo}.{ext}}，
 * 元数据（含 channel/verifiedAt/expireAt）落 credential 表，状态初始为 SUBMITTED（未核验）。
 * storage-root 由 {@code dianshi.credential.storage-root} 配置（默认 backend，即 backend/uploads/）。
 */
@Service
public class CredentialService {

    public static final String CHANNEL_MANUAL = "MANUAL";
    public static final String STATUS_SUBMITTED = "SUBMITTED";
    private static final Set<String> SUPPORTED_TYPES = Set.of("TEACHER_QUALIFICATION", "PROFESSIONAL", "DEGREE");
    private static final SecureRandom RANDOM = new SecureRandom();
    private static final DateTimeFormatter TIMESTAMP = DateTimeFormatter.ofPattern("yyyyMMddHHmmss")
            .withZone(ZoneOffset.UTC);

    private final CredentialRepository credentialRepository;
    private final TeacherRepository teacherRepository;
    private final Path storageRoot;

    public CredentialService(CredentialRepository credentialRepository,
                             TeacherRepository teacherRepository,
                             @Value("${dianshi.credential.storage-root:backend}") String storageRoot) {
        this.credentialRepository = credentialRepository;
        this.teacherRepository = teacherRepository;
        this.storageRoot = Path.of(storageRoot);
    }

    public CredentialUpload upload(long accountId, String type, String certNo,
                                   java.time.LocalDate issuedAt, java.time.LocalDate expireAt, byte[] fileBytes) {
        if (type == null || !SUPPORTED_TYPES.contains(type)) {
            throw new BusinessException(ErrorCode.BAD_REQUEST,
                    "type 仅支持 TEACHER_QUALIFICATION/PROFESSIONAL/DEGREE");
        }
        if (fileBytes == null || fileBytes.length == 0) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "材料文件不能为空");
        }
        Teacher teacher = teacherRepository.findByAccountId(accountId)
                .orElseThrow(() -> new BusinessException(ErrorCode.NOT_FOUND, "教师档案不存在: " + accountId));

        String credentialNo = nextCredentialNo();
        String fileRef = "uploads/" + teacher.teacherNo() + "/" + credentialNo + "." + guessExtension(fileBytes);
        Path target = storageRoot.resolve(fileRef).normalize();
        try {
            Files.createDirectories(target.getParent());
            Files.write(target, fileBytes);
        } catch (IOException e) {
            throw new IllegalStateException("资质材料写入失败: " + fileRef, e);
        }

        credentialRepository.insert(new CredentialRecord(credentialNo, teacher.teacherNo(), type, certNo,
                issuedAt, expireAt, CHANNEL_MANUAL, null, fileRef, STATUS_SUBMITTED));
        return new CredentialUpload(credentialNo, CHANNEL_MANUAL, null, expireAt, fileRef);
    }

    /** 按文件字节前缀猜测扩展名：jpg/png/pdf，其余 bin。 */
    static String guessExtension(byte[] fileBytes) {
        if (fileBytes.length >= 3 && (fileBytes[0] & 0xFF) == 0xFF && (fileBytes[1] & 0xFF) == 0xD8) {
            return "jpg";
        }
        if (fileBytes.length >= 4 && (fileBytes[0] & 0xFF) == 0x89 && fileBytes[1] == 'P'
                && fileBytes[2] == 'N' && fileBytes[3] == 'G') {
            return "png";
        }
        if (fileBytes.length >= 5 && new String(fileBytes, 0, 5, StandardCharsets.US_ASCII).equals("%PDF-")) {
            return "pdf";
        }
        return "bin";
    }

    private static String nextCredentialNo() {
        String tail = String.format("%06d", RANDOM.nextInt(1_000_000));
        return "CR" + TIMESTAMP.format(Instant.now()) + tail;
    }
}
