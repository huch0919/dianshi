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
 * 线下与安全契约锁定测试（T073，US8/FR-033/FR-034）。
 * <ul>
 *   <li>打卡：请求 required 为经纬度，响应 CheckinResult 含时间/距离/是否在范围内，
 *       且必须声明 {@code 409}（超出授课半径或课次状态不允许打卡）；</li>
 *   <li>SOS：请求 required 为课次与经纬度，202 响应 SosRecord 必须含
 *       {@code notifiedGuardian} 与 {@code notifiedOps} 双通道通知结果；</li>
 *   <li>教室预约：teacher-api 声明共享教室相关操作时其冲突响应必须为 409。</li>
 * </ul>
 * 契约删除任一被锁定字段或移除 409 声明，本测试即失败，从而在 contract-check 步骤拦下破坏性提交。
 */
class SafetyContractTest {

    private static final String CONTRACT_DIR = "specs/001-baseline-platform-spec/contracts";
    private static final String TEACHER_API = "teacher-api.yaml";
    private static final String IDEMPOTENCY_REF = "#/components/parameters/IdempotencyKey";

    private final ObjectMapper yaml = new ObjectMapper(new YAMLFactory());

    @Test
    void checkinLocksRequestResponseAndConflictResponse() throws IOException {
        Map<String, Object> document = document();
        Map<String, Object> post = operation(document, "/v1/teacher/lessons/{lessonNo}/checkin", "post");

        Map<String, Object> requestSchema = refTarget(document, post,
                "requestBody", "content", "application/json", "schema");
        assertThat(requestSchema.get("required"))
                .as("打卡请求 required 必须为经纬度")
                .asList()
                .containsExactly("latitude", "longitude");
        assertThat(asMap(requestSchema.get("properties")))
                .as("打卡请求可携带 firstVisit（首访强制行程共享）")
                .containsKey("firstVisit");

        assertThat(responseSchemaRef(post, "200"))
                .as("打卡成功响应必须指向 CheckinResult")
                .isEqualTo("#/components/schemas/CheckinResult");
        assertThat(asMap(post.get("responses")).keySet())
                .as("打卡必须声明 409（超出授课半径或课次状态不允许打卡）")
                .contains("409");
        assertThat(responseSchemaRef(post, "409"))
                .as("打卡 409 响应必须指向 Error")
                .isEqualTo("#/components/schemas/Error");
        assertThat(parameterRefs(post))
                .as("打卡必须携带幂等键参数")
                .contains(IDEMPOTENCY_REF);
    }

    @Test
    void checkinResultLocksDistanceAndRadiusFields() throws IOException {
        Map<String, Object> document = document();
        Map<String, Object> properties = asMap(schema(document, "CheckinResult").get("properties"));

        assertThat(properties)
                .as("CheckinResult 字段（删除任一字段本测试必须失败）")
                .containsKeys("checkinAt", "distanceMeters", "withinRadius");
        assertThat(asMap(properties.get("checkinAt")).get("format"))
                .as("checkinAt 必须为 date-time")
                .isEqualTo("date-time");
    }

    @Test
    void sosLocksDualChannelNotificationResponse() throws IOException {
        Map<String, Object> document = document();
        Map<String, Object> post = operation(document, "/v1/teacher/safety/sos", "post");

        Map<String, Object> requestSchema = refTarget(document, post,
                "requestBody", "content", "application/json", "schema");
        assertThat(requestSchema.get("required"))
                .as("SOS 请求 required 必须为课次与经纬度")
                .asList()
                .containsExactly("lessonNo", "latitude", "longitude");

        assertThat(responseSchemaRef(post, "202"))
                .as("SOS 受理响应必须指向 SosRecord")
                .isEqualTo("#/components/schemas/SosRecord");
        assertThat(parameterRefs(post))
                .as("SOS 必须携带幂等键参数")
                .contains(IDEMPOTENCY_REF);

        Map<String, Object> sosProperties = asMap(schema(document, "SosRecord").get("properties"));
        assertThat(sosProperties)
                .as("SosRecord 必须同时给出家长与运营双通道通知结果")
                .containsKeys("sosNo", "triggeredAt", "notifiedGuardian", "notifiedOps");
        assertThat(asMap(sosProperties.get("notifiedGuardian")).get("type")).isEqualTo("boolean");
        assertThat(asMap(sosProperties.get("notifiedOps")).get("type")).isEqualTo("boolean");
    }

    @Test
    void roomConflictDeclaredAs409WhenContractDefinesRoomBooking() throws IOException {
        Map<String, Object> document = document();
        Map<String, Object> paths = asMap(document.get("paths"));

        List<String> roomPaths = paths.keySet().stream()
                .filter(path -> path.toLowerCase().contains("room"))
                .toList();
        for (String path : roomPaths) {
            Map<String, Object> post = asMap(asMap(paths.get(path)).get("post"));
            if (post.isEmpty()) {
                continue;
            }
            assertThat(asMap(post.get("responses")).keySet())
                    .as("教室预约 %s 同时段冲突必须声明 409", path)
                    .contains("409");
        }
    }

    // ---------------------------------------------------------------- helpers

    private Map<String, Object> document() throws IOException {
        return yaml.readValue(Files.readString(contractFile()), new TypeReference<>() {
        });
    }

    private Path contractFile() {
        Path current = Path.of(System.getProperty("user.dir")).toAbsolutePath();
        while (current != null) {
            Path candidate = current.resolve(CONTRACT_DIR).resolve(TEACHER_API);
            if (Files.isRegularFile(candidate)) {
                return candidate;
            }
            current = current.getParent();
        }
        throw new IllegalStateException("未找到契约文件 " + CONTRACT_DIR + "/" + TEACHER_API);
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

    private Map<String, Object> refTarget(Map<String, Object> document, Map<String, Object> root, String... keys) {
        Object node = root;
        for (String key : keys) {
            node = asMap(node).get(key);
            assertThat(node).as("契约缺少节点 %s", String.join(".", keys)).isNotNull();
        }
        Object ref = asMap(node).get("$ref");
        if (ref != null) {
            node = resolve(document, String.valueOf(ref));
            assertThat(node).as("引用目标不存在：%s", ref).isNotNull();
        }
        return asMap(node);
    }

    private String responseSchemaRef(Map<String, Object> detail, String code) {
        Object schema = asMap(asMap(asMap(asMap(detail.get("responses")).get(code)).get("content"))
                .get("application/json")).get("schema");
        return String.valueOf(asMap(schema).get("$ref"));
    }

    private List<String> parameterRefs(Map<String, Object> detail) {
        if (detail.get("parameters") instanceof List<?> list) {
            return list.stream()
                    .map(item -> asMap(item).get("$ref"))
                    .filter(ref -> ref != null)
                    .map(String::valueOf)
                    .toList();
        }
        return List.of();
    }

    private Object resolve(Map<String, Object> document, String ref) {
        Object current = document;
        for (String token : ref.substring(2).split("/")) {
            if (!(current instanceof Map<?, ?> map)) {
                return null;
            }
            current = map.get(token.replace("~1", "/").replace("~0", "~"));
            if (current == null) {
                return null;
            }
        }
        return current;
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> asMap(Object value) {
        return value instanceof Map<?, ?> map ? (Map<String, Object>) map : Map.of();
    }
}
