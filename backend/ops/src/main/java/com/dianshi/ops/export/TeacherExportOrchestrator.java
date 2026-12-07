package com.dianshi.ops.export;

import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.SortedMap;
import java.util.TreeMap;
import java.util.concurrent.ThreadLocalRandom;

import com.dianshi.common.error.BusinessException;
import com.dianshi.common.error.ErrorCode;
import com.dianshi.common.export.ExportSlice;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.stereotype.Service;

/**
 * 教师全量导出编排（T090，FR-035/SC-011）：
 * <ul>
 *   <li>经 {@link DomainExportPort} 聚合资质（catalog）、评价与积分（reputation）、成交（booking）
 *       四类明细，ops 不跨域直查业务库；</li>
 *   <li>逐域校验切片主体与行内 {@code teacherNo}，混入他人数据即拒绝导出；</li>
 *   <li>生成 JSON 文件并以 SHA-256 写入 {@code export_task.file_digest}，下载凭证 24 小时有效。</li>
 * </ul>
 */
@Service
public class TeacherExportOrchestrator {

    public static final String CATEGORY_CREDENTIALS = "CREDENTIALS";
    public static final String CATEGORY_REVIEWS = "REVIEWS";
    public static final String CATEGORY_TRANSACTIONS = "TRANSACTIONS";
    public static final String CATEGORY_CREDITS = "CREDITS";

    public static final String PORT_CREDENTIAL = "credentialExportPort";
    public static final String PORT_FEEDBACK = "feedbackExportPort";
    public static final String PORT_TRANSACTION = "transactionExportPort";
    public static final String PORT_CREDIT = "creditExportPort";

    private static final Duration DOWNLOAD_TTL = Duration.ofHours(24);
    private static final DateTimeFormatter STAMP =
            DateTimeFormatter.ofPattern("yyyyMMddHHmmss").withZone(ZoneOffset.UTC);

    private final ExportTaskRepository repository;
    private final ExportFileStore fileStore;
    private final ObjectMapper objectMapper;
    private final Map<String, DomainExportPort> ports;

    public TeacherExportOrchestrator(ExportTaskRepository repository,
                                     ExportFileStore fileStore,
                                     ObjectMapper objectMapper,
                                     Map<String, DomainExportPort> ports) {
        this.repository = repository;
        this.fileStore = fileStore;
        this.objectMapper = objectMapper;
        this.ports = ports;
    }

    /** 生成教师导出任务（DONE），返回含下载凭证的任务。 */
    public ExportTask export(String teacherNo) {
        Map<String, ExportSlice> slices = new LinkedHashMap<>();
        slices.put(CATEGORY_CREDENTIALS, exportSlice(PORT_CREDENTIAL, teacherNo));
        slices.put(CATEGORY_REVIEWS, exportSlice(PORT_FEEDBACK, teacherNo));
        slices.put(CATEGORY_TRANSACTIONS, exportSlice(PORT_TRANSACTION, teacherNo));
        slices.put(CATEGORY_CREDITS, exportSlice(PORT_CREDIT, teacherNo));

        Instant now = Instant.now();
        String taskNo = "EXP" + STAMP.format(now) + ThreadLocalRandom.current().nextInt(1000, 9999);
        byte[] content = renderDocument(taskNo, teacherNo, "TEACHER", slices, false, List.of(), now);
        ExportFileStore.StoredFile stored = fileStore.write(taskNo, content);

        ExportTask task = new ExportTask(null, taskNo, teacherNo, "TEACHER", List.copyOf(slices.keySet()),
                ExportTask.Status.DONE.name(), stored.digest(), newDownloadToken(), now,
                now.plus(DOWNLOAD_TTL));
        return repository.save(task);
    }

    /**
     * 下载导出文件：校验下载凭证与 24 小时有效期。
     *
     * @param taskNo 任务号
     * @param token  下载凭证
     * @return 文件内容（摘要与 {@code file_digest} 一致）
     */
    public byte[] download(String taskNo, String token) {
        ExportTask task = repository.findByTaskNo(taskNo)
                .orElseThrow(() -> new BusinessException(ErrorCode.NOT_FOUND, "导出任务不存在：" + taskNo));
        if (token == null || !token.equals(task.downloadToken())) {
            throw new BusinessException(ErrorCode.FORBIDDEN, "下载凭证无效");
        }
        if (Instant.now().isAfter(task.expiresAt())) {
            throw new BusinessException(ErrorCode.CONFLICT, "下载凭证已过期");
        }
        return fileStore.read(taskNo);
    }

    /** 导出单域切片并校验主体归属。 */
    ExportSlice exportSlice(String portName, String teacherNo) {
        DomainExportPort port = ports.get(portName);
        if (port == null) {
            throw new BusinessException(ErrorCode.INTERNAL_ERROR, "缺少导出端口：" + portName);
        }
        ExportSlice slice = port.export(teacherNo, "TEACHER");
        assertOwnedBy(slice, teacherNo);
        return slice;
    }

    /** 主体校验：切片主体与行内 teacherNo 必须与请求一致。 */
    static void assertOwnedBy(ExportSlice slice, String teacherNo) {
        if (!teacherNo.equals(slice.subjectNo())) {
            throw new BusinessException(ErrorCode.INTERNAL_ERROR,
                    "导出切片主体不一致：" + slice.subjectNo());
        }
        for (Map<String, Object> row : slice.rows()) {
            Object rowTeacher = row.get("teacherNo");
            if (rowTeacher != null && !teacherNo.equals(String.valueOf(rowTeacher))) {
                throw new BusinessException(ErrorCode.INTERNAL_ERROR, "导出切片混入他人数据：" + rowTeacher);
            }
        }
    }

    /** 渲染导出文档并序列化为字节。 */
    byte[] renderDocument(String taskNo, String subjectNo, String subjectType,
                          Map<String, ExportSlice> slices, boolean minorMasked,
                          List<String> blockedFields, Instant generatedAt) {
        Map<String, Object> document = new LinkedHashMap<>();
        document.put("taskNo", taskNo);
        document.put("subjectNo", subjectNo);
        document.put("subjectType", subjectType);
        document.put("generatedAt", generatedAt.toString());
        document.put("minorMasked", minorMasked);
        document.put("blockedFields", blockedFields);
        SortedMap<String, Object> sections = new TreeMap<>();
        slices.forEach((category, slice) -> {
            Map<String, Object> section = new LinkedHashMap<>();
            section.put("domain", slice.domain());
            section.put("rowCount", slice.rowCount());
            section.put("rows", slice.rows());
            sections.put(category, section);
        });
        document.put("sections", sections);
        try {
            return objectMapper.writeValueAsBytes(document);
        } catch (JsonProcessingException ex) {
            throw new BusinessException(ErrorCode.INTERNAL_ERROR, "导出文档序列化失败", ex);
        }
    }

    private static String newDownloadToken() {
        return java.util.UUID.randomUUID().toString().replace("-", "");
    }
}
