package com.dianshi.api.contract;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.dataformat.yaml.YAMLFactory;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 教师入驻契约锁定测试（T013）：锁定 teacher-api.yaml 中入驻申请的请求字段、
 * 申请与档案响应字段、422/409 语义与幂等键要求。契约删除任何被锁定字段
 * （例如 TeacherProfile.verifyStatus）都会让本测试失败，从而在 contract-check
 * 步骤拦下破坏契约的提交。
 */
class TeacherOnboardingContractTest {

    private static final String CONTRACT_DIR = "specs/001-baseline-platform-spec/contracts";
    private static final String TEACHER_API = "teacher-api.yaml";
    private static final String IDEMPOTENCY_REF = "#/components/parameters/IdempotencyKey";

    private final ObjectMapper yaml = new ObjectMapper(new YAMLFactory());

    @Test
    void submitApplicationLocksRequiredRequestFieldsAnd422() throws IOException {
        Map<String, Object> document = document();
        Map<String, Object> post = operation(document, "/v1/teacher/applications", "post");

        Map<String, Object> createSchema = refTarget(document, post,
                "requestBody", "content", "application/json", "schema");
        assertThat(createSchema.get("required"))
                .as("ApplicationCreate.required")
                .asList()
                .contains("realNameRef", "certificates", "education", "teachYears");

        Map<String, Object> createProperties = asMap(createSchema.get("properties"));
        assertThat(createProperties.keySet())
                .as("ApplicationCreate.properties")
                .contains("realNameRef", "certificates", "education", "teachYears");

        Map<String, Object> certificateItem = asMap(asMap(createProperties.get("certificates")).get("items"));
        assertThat(certificateItem.get("required"))
                .as("certificates.items.required")
                .asList()
                .contains("type", "certNo", "issuedAt");

        assertThat(asMap(post.get("responses")).keySet())
                .as("submitApplication 必须声明 422 参数校验失败响应")
                .contains("422");
    }

    @Test
    void getApplicationLocksApplicationResponseModel() throws IOException {
        Map<String, Object> document = document();
        Map<String, Object> get = operation(document, "/v1/teacher/applications/{applicationNo}", "get");
        Map<String, Object> application = refTarget(document, get,
                "responses", "200", "content", "application/json", "schema");

        Map<String, Object> properties = asMap(application.get("properties"));
        assertThat(properties)
                .as("Application 响应字段")
                .containsKeys("applicationNo", "status", "rejectReasons", "submittedAt");
        assertThat(asMap(properties.get("status")).get("enum"))
                .as("Application.status 枚举必须恰为四态")
                .asList()
                .containsExactly("PENDING", "APPROVED", "REJECTED", "EXPIRED");
    }

    @Test
    void teacherProfileLocksCoreFields() throws IOException {
        Map<String, Object> document = document();
        Map<String, Object> teacherProfile = asMap(
                asMap(asMap(document.get("components")).get("schemas")).get("TeacherProfile"));
        assertThat(teacherProfile).as("TeacherProfile schema").isNotEmpty();
        assertThat(asMap(teacherProfile.get("properties")))
                .as("TeacherProfile 响应字段（契约删除任一字段本测试必须失败）")
                .containsKeys("verifyStatus", "creditScore", "feeTier", "unitPrice", "exposureQuota");
    }

    @Test
    void conflictSemanticsAreLocked() throws IOException {
        Map<String, Object> document = document();
        Map<String, Object> updateProfile = operation(document, "/v1/teacher/profile", "put");
        Map<String, Object> profileConflict = asMap(asMap(updateProfile.get("responses")).get("409"));
        assertThat(profileConflict).as("updateTeacherProfile 必须声明 409 响应").isNotEmpty();
        assertThat(String.valueOf(profileConflict.get("description")))
                .as("updateTeacherProfile 409 语义")
                .contains("审核未通过");

        Map<String, Object> reviewLesson = operation(document, "/v1/teacher/lessons/{lessonNo}/reviews", "post");
        assertThat(asMap(reviewLesson.get("responses")).keySet())
                .as("reviewLesson 必须声明 409 响应（一单一评）")
                .contains("409");
    }

    @Test
    void everyRequestBodyOperationRequiresIdempotencyKey() throws IOException {
        Map<String, Object> document = document();
        Map<String, Object> idempotencyKey = asMap(
                asMap(asMap(document.get("components")).get("parameters")).get("IdempotencyKey"));
        assertThat(idempotencyKey.get("name")).isEqualTo("Idempotency-Key");
        assertThat(idempotencyKey.get("in")).isEqualTo("header");
        assertThat(idempotencyKey.get("required")).isEqualTo(Boolean.TRUE);

        List<String> violations = new ArrayList<>();
        for (Map.Entry<String, Object> path : asMap(document.get("paths")).entrySet()) {
            for (Map.Entry<String, Object> operation : asMap(path.getValue()).entrySet()) {
                if (!isHttpMethod(operation.getKey())) {
                    continue;
                }
                Map<String, Object> detail = asMap(operation.getValue());
                if (!detail.containsKey("requestBody")) {
                    continue;
                }
                boolean hasIdempotencyKey = parameterRefs(detail).stream().anyMatch(IDEMPOTENCY_REF::equals);
                if (!hasIdempotencyKey) {
                    violations.add(asMap(operation.getValue()).get("operationId") + " " + path.getKey());
                }
            }
        }
        assertThat(violations).as("带 requestBody 的操作必须引用幂等键参数").isEmpty();
    }

    private Map<String, Object> document() throws IOException {
        return yaml.readValue(Files.readString(contractFile()), new TypeReference<>() {
        });
    }

    /** 自模块工作目录逐级向上定位契约文件，与 ContractSchemaTest 的定位方式一致。 */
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

    /** 沿路径取节点；终点节点若为 $ref 则解析到目标 schema。 */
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

    private List<String> parameterRefs(Map<String, Object> detail) {
        List<String> refs = new ArrayList<>();
        if (detail.get("parameters") instanceof List<?> list) {
            for (Object item : list) {
                Object ref = asMap(item).get("$ref");
                if (ref != null) {
                    refs.add(String.valueOf(ref));
                }
            }
        }
        return refs;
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

    private boolean isHttpMethod(String name) {
        return Set.of("get", "post", "put", "patch", "delete", "head", "options").contains(name);
    }
}
