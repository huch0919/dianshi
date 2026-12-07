package com.dianshi.ops.export;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import com.dianshi.common.export.ExportSlice;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * T091 验收：家长导出含 minorMasked=true 与 blockedFields（真实姓名、精确住址、证件号、行程轨迹），
 * blockedFields 取各域并集。
 */
class GuardianExportOrchestratorTest {

    @TempDir
    Path tempDir;

    @Test
    @DisplayName("各域裁剪并集：minorMasked=true 且 blockedFields 去重合并")
    void unionsMinorMaskingAcrossDomains() throws Exception {
        ObjectMapper mapper = new ObjectMapper();
        InMemoryExportTaskRepository repository = new InMemoryExportTaskRepository();
        ExportFileStore fileStore = new ExportFileStore(tempDir.toString());
        Map<String, DomainExportPort> ports = new LinkedHashMap<>();
        ports.put(GuardianExportOrchestrator.PORT_PROFILE, (subjectNo, type) ->
                ExportSlice.minorMasked("demand", subjectNo,
                        List.of(Map.of("recordType", "STUDENT_PROFILE", "studentNo", "S001")),
                        List.of("realName", "preciseAddress", "idCardNo")));
        ports.put(GuardianExportOrchestrator.PORT_TRANSACTION, (subjectNo, type) ->
                ExportSlice.minorMasked("booking", subjectNo,
                        List.of(Map.of("recordType", "ORDER", "orderNo", "O1")),
                        List.of("tripTrace", "realName")));
        ports.put(GuardianExportOrchestrator.PORT_FEEDBACK, (subjectNo, type) ->
                ExportSlice.of("reputation", subjectNo, List.of()));
        GuardianExportOrchestrator orchestrator = new GuardianExportOrchestrator(
                repository, fileStore, mapper, ports);

        ExportTask task = orchestrator.export("900");

        assertThat(task.subjectType()).isEqualTo("GUARDIAN");
        assertThat(task.includes()).containsExactly("PROFILES", "TRANSACTIONS", "FEEDBACK");
        byte[] file = Files.readAllBytes(tempDir.resolve(task.taskNo() + ".json"));
        assertThat(ExportFileStore.sha256(file)).isEqualTo(task.fileDigest());
        JsonNode document = mapper.readTree(file);
        assertThat(document.get("minorMasked").asBoolean()).isTrue();
        assertThat(document.get("blockedFields")).hasSize(4);
        assertThat(document.get("blockedFields").toString())
                .contains("realName", "preciseAddress", "idCardNo", "tripTrace");
        assertThat(document.get("sections").get("PROFILES").get("rowCount").asInt()).isEqualTo(1);
        assertThat(document.get("sections").get("TRANSACTIONS").get("rowCount").asInt()).isEqualTo(1);
    }

    /** 内存导出任务仓储。 */
    private static final class InMemoryExportTaskRepository implements ExportTaskRepository {
        private final Map<String, ExportTask> tasks = new LinkedHashMap<>();

        @Override
        public ExportTask save(ExportTask task) {
            ExportTask stored = new ExportTask(1L, task.taskNo(), task.subjectNo(), task.subjectType(),
                    task.includes(), task.status(), task.fileDigest(), task.downloadToken(),
                    task.createdAt(), task.expiresAt());
            tasks.put(stored.taskNo(), stored);
            return stored;
        }

        @Override
        public Optional<ExportTask> findByTaskNo(String taskNo) {
            return Optional.ofNullable(tasks.get(taskNo));
        }
    }
}
