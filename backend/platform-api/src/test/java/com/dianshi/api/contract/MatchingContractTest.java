package com.dianshi.api.contract;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.dataformat.yaml.YAMLFactory;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * 建档、匹配与追问契约锁定测试（T026）：锁定 parent-api.yaml 中需求建档请求
 * （DemandCreate 及监护人授权）、档案响应（Demand 版本化字段）、匹配理由
 * （MatchReason）、候选（Candidate）与匹配响应（MatchResponse）、候选不足 409
 * （InsufficientTeachers / RelaxableCondition）以及追问「为什么推荐他」
 * （Explanation）的字段契约。契约删除任何被锁定字段（例如 Explanation.reasons）
 * 都会让本测试失败，从而在 contract-check 步骤拦下破坏契约的提交。
 */
class MatchingContractTest {

    private static final String CONTRACT_DIR = "specs/001-baseline-platform-spec/contracts";
    private static final String PARENT_API = "parent-api.yaml";
    private static final String IDEMPOTENCY_REF = "#/components/parameters/IdempotencyKey";

    private final ObjectMapper yaml = new ObjectMapper(new YAMLFactory());

    @Test
    void createDemandLocksDemandCreateRequestContract() throws IOException {
        Map<String, Object> document = document();
        Map<String, Object> post = operation(document, "/v1/demands", "post");

        Map<String, Object> createSchema = refTarget(document, post,
                "requestBody", "content", "application/json", "schema");
        assertThat(createSchema.get("required"))
                .as("DemandCreate.required 必须恰为建档九项")
                .asList()
                .containsExactly("studentNo", "gradeBand", "weakSubjects", "personalityTags",
                        "learningGoal", "budgetMin", "budgetMax", "timeSlots", "mode");

        Map<String, Object> createProperties = asMap(createSchema.get("properties"));
        assertThat(asMap(createProperties.get("gradeBand")).get("enum"))
                .as("DemandCreate.gradeBand 枚举必须恰为四学段")
                .asList()
                .containsExactly("PRIMARY", "JUNIOR", "SENIOR", "ADULT");
        assertThat(asMap(createProperties.get("mode")).get("enum"))
                .as("DemandCreate.mode 枚举必须恰为三授课方式")
                .asList()
                .containsExactly("ONLINE", "OFFLINE", "EITHER");

        Map<String, Object> guardianConsent = asMap(createProperties.get("guardianConsent"));
        assertThat(asMap(guardianConsent.get("properties")))
                .as("guardianConsent 字段")
                .containsKeys("confirmed", "policyVersion", "channel");
        assertThat(guardianConsent.get("required"))
                .as("guardianConsent.required 必须含 confirmed 与 policyVersion")
                .asList()
                .contains("confirmed", "policyVersion");
    }

    @Test
    void demandResponseLocksVersionedProfileAndConsentFields() throws IOException {
        Map<String, Object> document = document();
        Map<String, Object> demand = schema(document, "Demand");
        List<Object> allOf = asList(demand.get("allOf"));
        assertThat(allOf).as("Demand 必须由 DemandCreate 扩展而来").hasSize(2);
        assertThat(String.valueOf(asMap(allOf.get(0)).get("$ref")))
                .as("Demand.allOf[0] 必须引用 DemandCreate")
                .isEqualTo("#/components/schemas/DemandCreate");

        Map<String, Object> properties = asMap(asMap(allOf.get(1)).get("properties"));
        assertThat(properties)
                .as("Demand 响应字段（契约删除任一字段本测试必须失败）")
                .containsKeys("demandNo", "version", "minorFlag", "consentStatus", "consentRef", "maskedFields");
        assertThat(asMap(properties.get("consentStatus")).get("enum"))
                .as("Demand.consentStatus 枚举必须恰为四态")
                .asList()
                .containsExactly("GRANTED", "REVOKED", "EXPIRED", "NOT_REQUIRED");
    }

    @Test
    void updateDemandLocksSuccessAndNotFoundResponses() throws IOException {
        Map<String, Object> document = document();
        Map<String, Object> put = operation(document, "/v1/demands/{demandNo}", "put");
        assertThat(asMap(put.get("responses")).keySet())
                .as("updateDemand 必须声明 200 与 404 响应")
                .contains("200", "404");
    }

    @Test
    void matchReasonLocksRequiredFieldsEnumAndColdStartFlag() throws IOException {
        Map<String, Object> document = document();
        Map<String, Object> matchReason = schema(document, "MatchReason");
        assertThat(matchReason.get("required"))
                .as("MatchReason.required")
                .asList()
                .containsExactly("featureCode", "featureLabel", "weightBps", "contribution", "evidence");
        assertThat(asMap(asMap(matchReason.get("properties")).get("featureCode")).get("enum"))
                .as("MatchReason.featureCode 枚举必须恰为六特征")
                .asList()
                .containsExactly("SUBJECT", "TIME", "LOCATION", "STYLE", "SIMILAR_EFFECT", "CREDIT");
        assertThat(asMap(asMap(matchReason.get("properties")).get("coldStart")).get("type"))
                .as("MatchReason.coldStart 必须为 boolean 属性（冷启动中性分标记）")
                .isEqualTo("boolean");
    }

    @Test
    void candidateLocksRequiredFieldsAndExplainableReasons() throws IOException {
        Map<String, Object> document = document();
        Map<String, Object> candidate = schema(document, "Candidate");
        assertThat(candidate.get("required"))
                .as("Candidate.required")
                .asList()
                .containsExactly("teacherNo", "displayName", "unitPrice", "reasons", "totalScore");
        Map<String, Object> reasons = asMap(asMap(candidate.get("properties")).get("reasons"));
        assertThat(reasons.get("minItems")).as("Candidate.reasons.minItems 至少一条理由").isEqualTo(1);
        assertThat(String.valueOf(asMap(reasons.get("items")).get("$ref")))
                .as("Candidate.reasons.items 必须指向 MatchReason")
                .isEqualTo("#/components/schemas/MatchReason");
    }

    @Test
    void matchResponseLocksShapeAndCandidateCap() throws IOException {
        Map<String, Object> document = document();
        Map<String, Object> matchResponse = schema(document, "MatchResponse");
        assertThat(matchResponse.get("required"))
                .as("MatchResponse.required")
                .asList()
                .containsExactly("matchNo", "weightVersion", "candidates");
        assertThat(asMap(asMap(matchResponse.get("properties")).get("candidates")).get("maxItems"))
                .as("MatchResponse.candidates.maxItems 最多 5 位候选")
                .isEqualTo(5);
    }

    @Test
    void createMatchLocks409WithRelaxableConditions() throws IOException {
        Map<String, Object> document = document();
        Map<String, Object> post = operation(document, "/v1/matches", "post");
        assertThat(asMap(post.get("responses")).keySet())
                .as("createMatch 必须声明 409 候选不足响应")
                .contains("409");

        Map<String, Object> insufficient = schema(document, "InsufficientTeachers");
        List<Object> allOf = asList(insufficient.get("allOf"));
        assertThat(String.valueOf(asMap(allOf.get(0)).get("$ref")))
                .as("InsufficientTeachers 必须扩展 Error")
                .isEqualTo("#/components/schemas/Error");
        Map<String, Object> properties = asMap(asMap(allOf.get(1)).get("properties"));
        assertThat(properties)
                .as("InsufficientTeachers 扩展字段")
                .containsKeys("insufficientReason", "relaxable");
        assertThat(asMap(properties.get("relaxable")).get("minItems"))
                .as("InsufficientTeachers.relaxable.minItems 至少一条放宽建议")
                .isEqualTo(1);

        Map<String, Object> condition = schema(document, "RelaxableCondition");
        assertThat(condition.get("required"))
                .as("RelaxableCondition.required")
                .asList()
                .containsExactly("code", "currentValue", "suggestedValue", "estimatedNewCandidates");
        assertThat(asMap(asMap(condition.get("properties")).get("code")).get("enum"))
                .as("RelaxableCondition.code 枚举必须恰为五类放宽条件")
                .asList()
                .containsExactly("DISTANCE", "TIME", "STYLE", "BUDGET", "ONLINE");
    }

    @Test
    void explainRecommendationLocksExplanationContract() throws IOException {
        Map<String, Object> document = document();
        Map<String, Object> post = operation(document, "/v1/matches/{matchNo}/teachers/{teacherNo}/explain", "post");
        Object responseSchema = asMap(asMap(asMap(asMap(post.get("responses")).get("200")).get("content"))
                .get("application/json")).get("schema");
        assertThat(asMap(responseSchema).get("$ref"))
                .as("explainRecommendation 200 响应必须指向 Explanation")
                .isEqualTo("#/components/schemas/Explanation");
        assertExplanationLocked(document);
    }

    @Test
    void demandAndMatchWriteOperationsReferenceIdempotencyKey() throws IOException {
        Map<String, Object> document = document();
        assertThat(parameterRefs(operation(document, "/v1/demands", "post")))
                .as("createDemand 必须引用幂等键参数")
                .contains(IDEMPOTENCY_REF);
        assertThat(parameterRefs(operation(document, "/v1/matches", "post")))
                .as("createMatch 必须引用幂等键参数")
                .contains(IDEMPOTENCY_REF);
        assertThat(parameterRefs(operation(document, "/v1/demands/{demandNo}", "put")))
                .as("updateDemand 必须引用幂等键参数")
                .contains(IDEMPOTENCY_REF);
    }

    /**
     * 内存变异自检：在解析后的文档副本中删除 Explanation.reasons，
     * 契约锁断言必须失败——证明「契约删除该字段时本测试必失败」真实有效，
     * 而非恒真断言。不改契约文件。
     */
    @Test
    void removingReasonsFromExplanationIsCaughtByLock() throws IOException {
        Map<String, Object> document = document();
        Map<String, Object> explanation = schema(document, "Explanation");
        asList(explanation.get("required")).remove("reasons");
        asMap(explanation.get("properties")).remove("reasons");
        assertThatThrownBy(() -> assertExplanationLocked(document))
                .as("内存模拟删除 Explanation.reasons 后，契约锁必须失败")
                .isInstanceOf(AssertionError.class);
    }

    /** Explanation 契约锁：required、reasons 下限与指向、coldStart 属性，供主断言与内存变异自检共用。 */
    private void assertExplanationLocked(Map<String, Object> document) {
        Map<String, Object> explanation = schema(document, "Explanation");
        assertThat(explanation.get("required"))
                .as("Explanation.required")
                .asList()
                .containsExactly("teacherNo", "totalScore", "reasons");
        Map<String, Object> reasons = asMap(asMap(explanation.get("properties")).get("reasons"));
        assertThat(reasons.get("minItems")).as("Explanation.reasons.minItems 至少一条理由").isEqualTo(1);
        assertThat(String.valueOf(asMap(reasons.get("items")).get("$ref")))
                .as("Explanation.reasons.items 必须指向 MatchReason")
                .isEqualTo("#/components/schemas/MatchReason");
        assertThat(asMap(asMap(explanation.get("properties")).get("coldStart")).get("type"))
                .as("Explanation.coldStart 必须为 boolean 属性")
                .isEqualTo("boolean");
    }

    private Map<String, Object> document() throws IOException {
        return yaml.readValue(Files.readString(contractFile()), new TypeReference<>() {
        });
    }

    /** 自模块工作目录逐级向上定位契约文件，与 TeacherOnboardingContractTest 的定位方式一致。 */
    private Path contractFile() {
        Path current = Path.of(System.getProperty("user.dir")).toAbsolutePath();
        while (current != null) {
            Path candidate = current.resolve(CONTRACT_DIR).resolve(PARENT_API);
            if (Files.isRegularFile(candidate)) {
                return candidate;
            }
            current = current.getParent();
        }
        throw new IllegalStateException("未找到契约文件 " + CONTRACT_DIR + "/" + PARENT_API);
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

    private List<Object> asList(Object value) {
        return value instanceof List<?> list ? (List<Object>) list : List.of();
    }
}
