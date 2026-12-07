package com.dianshi.ops.export;

import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ThreadLocalRandom;

import com.dianshi.common.error.BusinessException;
import com.dianshi.common.error.ErrorCode;
import com.dianshi.common.export.ExportSlice;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.stereotype.Service;

/**
 * 家长侧导出编排（T091，FR-035/FR-038）：
 * <ul>
 *   <li>聚合需求档案（demand）、订单与课次（booking）、评价（reputation）三类明细；</li>
 *   <li>{@code minorMasked} 与 {@code blockedFields} 取各域并集，不重复判定；</li>
 *   <li>生成 JSON 文件并以 SHA-256 写入 {@code export_task.file_digest}，下载凭证 24 小时有效。</li>
 * </ul>
 */
@Service
public class GuardianExportOrchestrator {

    public static final String CATEGORY_PROFILES = "PROFILES";
    public static final String CATEGORY_TRANSACTIONS = "TRANSACTIONS";
    public static final String CATEGORY_FEEDBACK = "FEEDBACK";

    public static final String PORT_PROFILE = "profileExportPort";
    public static final String PORT_TRANSACTION = "transactionExportPort";
    public static final String PORT_FEEDBACK = "feedbackExportPort";

    private static final Duration DOWNLOAD_TTL = Duration.ofHours(24);
    private static final DateTimeFormatter STAMP =
            DateTimeFormatter.ofPattern("yyyyMMddHHmmss").withZone(ZoneOffset.UTC);

    private final ExportTaskRepository repository;
    private final ExportFileStore fileStore;
    private final ObjectMapper objectMapper;
    private final Map<String, DomainExportPort> ports;

    public GuardianExportOrchestrator(ExportTaskRepository repository,
                                      ExportFileStore fileStore,
                                      ObjectMapper objectMapper,
                                      Map<String, DomainExportPort> ports) {
        this.repository = repository;
        this.fileStore = fileStore;
        this.objectMapper = objectMapper;
        this.ports = ports;
    }

    /** 生成家长导出任务（DONE），返回含下载凭证的任务。 */
    public ExportTask export(String guardianNo) {
        Map<String, ExportSlice> slices = new LinkedHashMap<>();
        slices.put(CATEGORY_PROFILES, exportSlice(PORT_PROFILE, guardianNo));
        slices.put(CATEGORY_TRANSACTIONS, exportSlice(PORT_TRANSACTION, guardianNo));
        slices.put(CATEGORY_FEEDBACK, exportSlice(PORT_FEEDBACK, guardianNo));

        boolean minorMasked = slices.values().stream().anyMatch(ExportSlice::minorMasked);
        List<String> blockedFields = unionBlockedFields(slices.values());

        Instant now = Instant.now();
        String taskNo = "EXP" + STAMP.format(now) + ThreadLocalRandom.current().nextInt(1000, 9999);
        byte[] content = render(taskNo, guardianNo, slices, minorMasked, blockedFields, now);
        ExportFileStore.StoredFile stored = fileStore.write(taskNo, content);

        ExportTask task = new ExportTask(null, taskNo, guardianNo, "GUARDIAN", List.copyOf(slices.keySet()),
                ExportTask.Status.DONE.name(), stored.digest(), java.util.UUID.randomUUID().toString()
                .replace("-", ""), now, now.plus(DOWNLOAD_TTL));
        return repository.save(task);
    }

    /** 各域 blockedFields 并集（去重、保持首次出现顺序）。 */
    static List<String> unionBlockedFields(Iterable<ExportSlice> slices) {
        LinkedHashSet<String> union = new LinkedHashSet<>();
        for (ExportSlice slice : slices) {
            union.addAll(slice.blockedFields());
        }
        return new ArrayList<>(union);
    }

    private ExportSlice exportSlice(String portName, String guardianNo) {
        DomainExportPort port = ports.get(portName);
        if (port == null) {
            throw new BusinessException(ErrorCode.INTERNAL_ERROR, "缺少导出端口：" + portName);
        }
        ExportSlice slice = port.export(guardianNo, "GUARDIAN");
        if (!guardianNo.equals(slice.subjectNo())) {
            throw new BusinessException(ErrorCode.INTERNAL_ERROR,
                    "导出切片主体不一致：" + slice.subjectNo());
        }
        return slice;
    }

    private byte[] render(String taskNo, String subjectNo, Map<String, ExportSlice> slices,
                          boolean minorMasked, List<String> blockedFields, Instant generatedAt) {
        Map<String, Object> document = new LinkedHashMap<>();
        document.put("taskNo", taskNo);
        document.put("subjectNo", subjectNo);
        document.put("subjectType", "GUARDIAN");
        document.put("generatedAt", generatedAt.toString());
        document.put("minorMasked", minorMasked);
        document.put("blockedFields", blockedFields);
        Map<String, Object> sections = new LinkedHashMap<>();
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
}
