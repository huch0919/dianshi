package com.dianshi.ops.export;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import com.dianshi.common.error.BusinessException;
import com.dianshi.common.error.ErrorCode;
import com.dianshi.common.export.ExportSlice;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * T090 验收：四类明细逐条一致；不含他人数据；file_digest 与下载文件一致；
 * ops 无业务库 DataSource 配置（启动期断言）。
 */
class TeacherExportOrchestratorTest {

    @TempDir
    Path tempDir;

    private final ObjectMapper mapper = new ObjectMapper();
    private InMemoryExportTaskRepository repository;
    private ExportFileStore fileStore;
    private TeacherExportOrchestrator orchestrator;

    @BeforeEach
    void setUp() {
        repository = new InMemoryExportTaskRepository();
        fileStore = new ExportFileStore(tempDir.toString());
        Map<String, DomainExportPort> ports = new LinkedHashMap<>();
        ports.put(TeacherExportOrchestrator.PORT_CREDENTIAL, (subjectNo, type) ->
                ExportSlice.of("catalog", subjectNo, List.of(
                        Map.of("recordType", "CREDENTIAL", "credentialNo", "C1", "teacherNo", subjectNo))));
        ports.put(TeacherExportOrchestrator.PORT_FEEDBACK, (subjectNo, type) ->
                ExportSlice.of("reputation", subjectNo, List.of(
                        Map.of("recordType", "REVIEW", "reviewNo", "R1", "teacherNo", subjectNo))));
        ports.put(TeacherExportOrchestrator.PORT_TRANSACTION, (subjectNo, type) ->
                ExportSlice.of("booking", subjectNo, List.of(
                        Map.of("recordType", "ORDER", "orderNo", "O1"),
                        Map.of("recordType", "LESSON", "lessonNo", "L1"))));
        ports.put(TeacherExportOrchestrator.PORT_CREDIT, (subjectNo, type) ->
                ExportSlice.of("reputation", subjectNo, List.of(
                        Map.of("recordType", "CREDIT_SNAPSHOT", "score", 700, "teacherNo", subjectNo))));
        orchestrator = new TeacherExportOrchestrator(repository, fileStore, mapper, ports);
    }

    @AfterEach
    void tearDown() {
        repository = null;
    }

    @Test
    @DisplayName("四类明细逐条一致，file_digest 与下载文件一致")
    void exportsFourCategoriesWithMatchingDigest() throws Exception {
        ExportTask task = orchestrator.export("T001");

        assertThat(task.status()).isEqualTo(ExportTask.Status.DONE.name());
        assertThat(task.includes()).containsExactly("CREDENTIALS", "REVIEWS", "TRANSACTIONS", "CREDITS");
        assertThat(task.expiresAt()).isAfter(Instant.now().plusSeconds(23 * 3600));

        byte[] file = Files.readAllBytes(tempDir.resolve(task.taskNo() + ".json"));
        assertThat(ExportFileStore.sha256(file)).isEqualTo(task.fileDigest());
        assertThat(fileStore.read(task.taskNo())).isEqualTo(file);

        JsonNode document = mapper.readTree(file);
        assertThat(document.get("subjectNo").asText()).isEqualTo("T001");
        assertThat(document.get("sections").get("CREDENTIALS").get("rowCount").asInt()).isEqualTo(1);
        assertThat(document.get("sections").get("REVIEWS").get("rowCount").asInt()).isEqualTo(1);
        assertThat(document.get("sections").get("TRANSACTIONS").get("rowCount").asInt()).isEqualTo(2);
        assertThat(document.get("sections").get("CREDITS").get("rowCount").asInt()).isEqualTo(1);
        assertThat(document.get("sections").get("TRANSACTIONS").get("rows").get(0).get("orderNo").asText())
                .isEqualTo("O1");
    }

    @Test
    @DisplayName("切片主体不一致或混入他人数据：拒绝导出")
    void rejectsOtherTeacherData() {
        Map<String, DomainExportPort> badPorts = new LinkedHashMap<>();
        badPorts.put(TeacherExportOrchestrator.PORT_CREDENTIAL, (subjectNo, type) ->
                ExportSlice.of("catalog", "T999", List.of(Map.of("credentialNo", "C1"))));
        badPorts.put(TeacherExportOrchestrator.PORT_FEEDBACK, (subjectNo, type) ->
                ExportSlice.of("reputation", subjectNo, List.of()));
        badPorts.put(TeacherExportOrchestrator.PORT_TRANSACTION, (subjectNo, type) ->
                ExportSlice.of("booking", subjectNo, List.of()));
        badPorts.put(TeacherExportOrchestrator.PORT_CREDIT, (subjectNo, type) ->
                ExportSlice.of("reputation", subjectNo, List.of()));
        TeacherExportOrchestrator bad = new TeacherExportOrchestrator(repository, fileStore, mapper, badPorts);

        assertThatThrownBy(() -> bad.export("T001"))
                .isInstanceOf(BusinessException.class)
                .extracting(ex -> ((BusinessException) ex).errorCode())
                .isEqualTo(ErrorCode.INTERNAL_ERROR);

        Map<String, DomainExportPort> mixedPorts = new LinkedHashMap<>();
        mixedPorts.put(TeacherExportOrchestrator.PORT_CREDENTIAL, (subjectNo, type) ->
                ExportSlice.of("catalog", subjectNo, List.of(Map.of("teacherNo", "T999"))));
        mixedPorts.put(TeacherExportOrchestrator.PORT_FEEDBACK, (subjectNo, type) ->
                ExportSlice.of("reputation", subjectNo, List.of()));
        mixedPorts.put(TeacherExportOrchestrator.PORT_TRANSACTION, (subjectNo, type) ->
                ExportSlice.of("booking", subjectNo, List.of()));
        mixedPorts.put(TeacherExportOrchestrator.PORT_CREDIT, (subjectNo, type) ->
                ExportSlice.of("reputation", subjectNo, List.of()));
        TeacherExportOrchestrator mixed = new TeacherExportOrchestrator(repository, fileStore, mapper, mixedPorts);

        assertThatThrownBy(() -> mixed.export("T001"))
                .isInstanceOf(BusinessException.class)
                .extracting(ex -> ((BusinessException) ex).errorCode())
                .isEqualTo(ErrorCode.INTERNAL_ERROR);
    }

    @Test
    @DisplayName("下载凭证：正确凭证可下载，错误凭证 403，过期 409")
    void downloadRequiresValidUnexpiredToken() {
        ExportTask task = orchestrator.export("T001");

        assertThat(orchestrator.download(task.taskNo(), task.downloadToken()))
                .isEqualTo(fileStore.read(task.taskNo()));
        assertThatThrownBy(() -> orchestrator.download(task.taskNo(), "wrong"))
                .isInstanceOf(BusinessException.class)
                .extracting(ex -> ((BusinessException) ex).errorCode())
                .isEqualTo(ErrorCode.FORBIDDEN);

        repository.save(new ExportTask(null, "EXP-OLD", "T001", "TEACHER", List.of("CREDENTIALS"),
                ExportTask.Status.DONE.name(), "digest", "token-old", Instant.now().minusSeconds(86400 * 2),
                Instant.now().minusSeconds(3600)));
        assertThatThrownBy(() -> orchestrator.download("EXP-OLD", "token-old"))
                .isInstanceOf(BusinessException.class)
                .extracting(ex -> ((BusinessException) ex).errorCode())
                .isEqualTo(ErrorCode.CONFLICT);
    }

    @Test
    @DisplayName("ops 无业务库 DataSource 配置：启动期断言通过")
    void opsHasNoBusinessDataSourceWiring() {
        new OpsDataSourceGuard().scan();
    }

    /** 内存导出任务仓储。 */
    private static final class InMemoryExportTaskRepository implements ExportTaskRepository {
        private final Map<String, ExportTask> tasks = new LinkedHashMap<>();
        private long seq = 0;

        @Override
        public ExportTask save(ExportTask task) {
            ExportTask stored = new ExportTask(++seq, task.taskNo(), task.subjectNo(), task.subjectType(),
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
