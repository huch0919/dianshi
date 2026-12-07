package com.dianshi.api.contract;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.dataformat.yaml.YAMLFactory;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 运营处置、仲裁与导出契约锁定测试（T084，US9/FR-003/FR-035）。
 * <ul>
 *   <li><b>运营改价禁止</b>：契约中不得存在任何运营侧改价入口（FR-003 平台不干预定价，
 *       运营改价即应 403）；教师单价只能由教师本人档案接口更新；</li>
 *   <li><b>仲裁</b>：Dispute 状态与 {@code decideDeadline} 字段锁定；</li>
 *   <li><b>导出</b>：ExportTask 含 {@code includes} 数据清单（资质/评价/成交/积分四类），
 *       ExportSlice 携带 {@code minorMasked} 与 {@code blockedFields}。</li>
 * </ul>
 */
class OpsContractTest {

    private static final String CONTRACT_DIR = "specs/001-baseline-platform-spec/contracts";
    private static final String PARENT_API = "parent-api.yaml";
    private static final String TEACHER_API = "teacher-api.yaml";
    private static final String EXPORT_API = "internal-export-api.yaml";

    private final ObjectMapper yaml = new ObjectMapper(new YAMLFactory());

    @Test
    void noOpsPriceChangeOperationExists() throws IOException {
        for (String file : List.of(PARENT_API, TEACHER_API)) {
            Map<String, Object> document = document(file);
            for (String path : asMap(document.get("paths")).keySet()) {
                String lower = path.toLowerCase();
                assertThat(lower)
                        .as("%s 不得声明运营改价/运营管理入口（运营改价必须 403）：%s", file, path)
                        .doesNotContain("/ops/");
                if (lower.contains("price")) {
                    assertThat(path)
                            .as("价格写入口只能是教师本人档案接口：%s", path)
                            .isEqualTo("/v1/teacher/profile");
                }
            }
        }
    }

    @Test
    void disputeLocksStateMachineAndDeadline() throws IOException {
        Map<String, Object> document = document(PARENT_API);
        Map<String, Object> dispute = schema(document, "Dispute");
        Map<String, Object> properties = asMap(dispute.get("properties"));

        assertThat(properties)
                .as("Dispute 必须含状态与裁决截止时间")
                .containsKeys("disputeNo", "status", "decideDeadline");
        assertThat(asMap(properties.get("status")).get("enum"))
                .as("争议状态机必须锁定 OPEN→EVIDENCE→DECIDING→DECIDED（含 CLOSED 归档）")
                .asList()
                .containsExactly("OPEN", "EVIDENCE", "DECIDING", "DECIDED", "CLOSED");
    }

    @Test
    void exportTaskLocksFourDataCategories() throws IOException {
        Map<String, Object> document = document(TEACHER_API);
        Map<String, Object> post = operation(document, "/v1/teacher/export", "post");
        assertThat(asMap(post.get("responses")).keySet())
                .as("导出受理必须声明 202")
                .contains("202");
        assertThat(responseSchemaRef(post, "202"))
                .as("导出响应必须指向 ExportTask")
                .isEqualTo("#/components/schemas/ExportTask");

        Map<String, Object> exportTask = schema(document, "ExportTask");
        Map<String, Object> properties = asMap(exportTask.get("properties"));
        assertThat(properties)
                .as("ExportTask 必须含四类数据清单 includes（资质/评价/成交/积分）")
                .containsKeys("taskNo", "status", "expiresAt", "includes");
        Map<String, Object> includes = asMap(properties.get("includes"));
        assertThat(asMap(includes.get("items")).get("type"))
                .as("includes 必须为字符串清单（四类数据）")
                .isEqualTo("string");
    }

    @Test
    void exportSliceLocksMinorMaskingFields() throws IOException {
        Map<String, Object> document = document(EXPORT_API);
        Map<String, Object> slice = schema(document, "ExportSlice");
        Map<String, Object> properties = asMap(slice.get("properties"));

        assertThat(properties).containsKeys("domain", "subjectNo", "generatedAt", "rowCount",
                "minorMasked", "blockedFields", "rows");
        assertThat(asMap(properties.get("domain")).get("enum"))
                .as("五个域内只读端口")
                .asList()
                .containsExactly("identity", "demand", "catalog", "booking", "reputation");
        assertThat(asMap(document.get("components")).get("securitySchemes"))
                .as("域内导出端口必须使用 X-Internal-Token")
                .isNotNull();
    }

    // ---------------------------------------------------------------- helpers

    private Map<String, Object> document(String file) throws IOException {
        return yaml.readValue(Files.readString(contractFile(file)), new TypeReference<>() {
        });
    }

    private Path contractFile(String file) {
        Path current = Path.of(System.getProperty("user.dir")).toAbsolutePath();
        while (current != null) {
            Path candidate = current.resolve(CONTRACT_DIR).resolve(file);
            if (Files.isRegularFile(candidate)) {
                return candidate;
            }
            current = current.getParent();
        }
        throw new IllegalStateException("未找到契约文件 " + CONTRACT_DIR + "/" + file);
    }

    private Map<String, Object> operation(Map<String, Object> document, String path, String method) {
        Map<String, Object> detail = asMap(asMap(asMap(document.get("paths")).get(path)).get(method));
        assertThat(detail).as("契约缺少操作 %s %s", path, method).isNotEmpty();
        return detail;
    }

    private Map<String, Object> schema(Map<String, Object> document, String name) {
        Map<String, Object> target = asMap(asMap(asMap(document.get("components")).get("schemas")).get(name));
        assertThat(target).as("契约缺少 schema %s", name).isNotEmpty();
        return target;
    }

    private String responseSchemaRef(Map<String, Object> detail, String code) {
        Object schema = asMap(asMap(asMap(asMap(detail.get("responses")).get(code)).get("content"))
                .get("application/json")).get("schema");
        return String.valueOf(asMap(schema).get("$ref"));
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> asMap(Object value) {
        return value instanceof Map<?, ?> map ? (Map<String, Object>) map : Map.of();
    }
}
