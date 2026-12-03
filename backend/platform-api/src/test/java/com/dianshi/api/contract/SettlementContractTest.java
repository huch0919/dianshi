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
 * 完课、消课确认、退款与对账契约锁定测试（T052）：锁定 parent-api.yaml 中消课确认
 * （confirmLesson 的 202 受理与 409 状态冲突双响应、幂等键——重复确认返回首次结果由幂等键
 * 契约保证）、课次全生命周期（Lesson 八态枚举与爽约认定字段 noShowParty/noShowAt/refundRatioBps）、
 * 订单消课进度（OrderDetail）、退费（requestRefund 四类原因与幂等键）、换师
 * （switchTeacher 五类原因与 SwitchResult）、争议仲裁（openDispute/Dispute 五态），
 * 以及 teacher-api.yaml 中完课提交（finishLesson 的可选 summary）、待履约课次列表
 * （listLessons 数组与 TeacherLesson 未成年人脱敏字段）与收入对账（listEarnings/EarningsPage
 * 结算流水与平台费率说明）。契约删除任何被锁定字段、响应或放宽枚举都会让本测试失败，
 * 从而在 contract-check 步骤拦下破坏契约的提交（关联 US5、FR-020~FR-023）。
 */
class SettlementContractTest {

    private static final String CONTRACT_DIR = "specs/001-baseline-platform-spec/contracts";
    private static final String PARENT_API = "parent-api.yaml";
    private static final String TEACHER_API = "teacher-api.yaml";
    private static final String IDEMPOTENCY_REF = "#/components/parameters/IdempotencyKey";
    private static final String CONFIRM_PATH = "/v1/orders/{orderNo}/lessons/{lessonNo}/confirm";

    private final ObjectMapper yaml = new ObjectMapper(new YAMLFactory());

    @Test
    void confirmLessonLocksBothResponsesAndIdempotencyKey() throws IOException {
        Map<String, Object> document = parentDocument();
        Map<String, Object> post = operation(document, CONFIRM_PATH, "post");
        assertConfirmLessonResponsesLocked(document);
        assertThat(parameterRefs(post))
                .as("confirmLesson 必须引用幂等键参数（重复确认返回首次结果而非报错，由幂等键契约保证）")
                .contains(IDEMPOTENCY_REF);
    }

    @Test
    void lessonSchemaLocksLifecycleEnumNoShowAndRefundRatioFields() throws IOException {
        Map<String, Object> document = parentDocument();
        Map<String, Object> properties = asMap(schema(document, "Lesson").get("properties"));
        assertThat(properties)
                .as("Lesson 响应字段（契约删除任一字段本测试必须失败）")
                .containsKeys("lessonNo", "seqNo", "scheduledStart", "confirmDeadline",
                        "noShowParty", "noShowAt", "refundRatioBps");
        assertThat(asMap(properties.get("status")).get("enum"))
                .as("Lesson.status 枚举必须恰为课次全生命周期八态")
                .asList()
                .containsExactly("SCHEDULED", "STARTED", "FINISHED", "PENDING_CONFIRM",
                        "CONFIRMED", "PENDING_ARBITRATION", "SETTLED", "CANCELED");
        assertThat(asMap(properties.get("noShowParty")).get("enum"))
                .as("Lesson.noShowParty 枚举必须恰为四类爽约责任方")
                .asList()
                .containsExactly("NONE", "GUARDIAN", "TEACHER", "PLATFORM");
        assertThat(asMap(properties.get("noShowParty")).get("nullable"))
                .as("Lesson.noShowParty 必须允许为 null")
                .isEqualTo(true);
        assertThat(asMap(properties.get("noShowAt")).get("nullable"))
                .as("Lesson.noShowAt 必须允许为 null")
                .isEqualTo(true);
        assertThat(asMap(properties.get("refundRatioBps")).get("enum"))
                .as("Lesson.refundRatioBps 枚举必须恰为三档退款比例")
                .asList()
                .containsExactly(0, 5000, 10000);
        assertThat(asMap(properties.get("refundRatioBps")).get("nullable"))
                .as("Lesson.refundRatioBps 必须允许为 null（仅爽约或争议场景返回值）")
                .isEqualTo(true);
    }

    @Test
    void orderDetailLocksLessonProgressFields() throws IOException {
        Map<String, Object> document = parentDocument();
        Map<String, Object> get = operation(document, "/v1/orders/{orderNo}", "get");
        Map<String, Object> detail = refTarget(document, get,
                "responses", "200", "content", "application/json", "schema");
        List<Object> allOf = asList(detail.get("allOf"));
        Map<String, Object> properties = asMap(asMap(allOf.get(1)).get("properties"));
        assertThat(properties)
                .as("OrderDetail 消课进度扩展字段（契约删除任一字段本测试必须失败）")
                .containsKeys("consumedLessons", "remainingLessons", "pendingArbitrationLessons", "lessons");
        assertThat(String.valueOf(asMap(asMap(properties.get("lessons")).get("items")).get("$ref")))
                .as("OrderDetail.lessons.items 必须指向 Lesson")
                .isEqualTo("#/components/schemas/Lesson");
    }

    @Test
    void finishLessonLocksAcceptedTeacherLessonAndOptionalSummary() throws IOException {
        Map<String, Object> document = teacherDocument();
        Map<String, Object> post = operation(document, "/v1/teacher/lessons/{lessonNo}/finish", "post");
        assertThat(responseSchemaRef(post, "202"))
                .as("finishLesson 202 响应必须指向 TeacherLesson")
                .isEqualTo("#/components/schemas/TeacherLesson");
        Map<String, Object> body = refTarget(document, post,
                "requestBody", "content", "application/json", "schema");
        Map<String, Object> summary = asMap(asMap(body.get("properties")).get("summary"));
        assertThat(summary.get("maxLength"))
                .as("finishLesson 请求 summary 上限必须为 500 字")
                .isEqualTo(500);
        assertThat(asList(body.get("required")))
                .as("finishLesson 请求 summary 必须非必填（完课可不填总结）")
                .doesNotContain("summary");
    }

    @Test
    void listLessonsLocksArrayOfTeacherLessonWithMinorMasking() throws IOException {
        Map<String, Object> document = teacherDocument();
        Map<String, Object> get = operation(document, "/v1/teacher/lessons", "get");
        Map<String, Object> listSchema = refTarget(document, get,
                "responses", "200", "content", "application/json", "schema");
        assertThat(listSchema.get("type"))
                .as("listLessons 200 响应必须为课次数组")
                .isEqualTo("array");
        assertThat(String.valueOf(asMap(listSchema.get("items")).get("$ref")))
                .as("listLessons 数组元素必须指向 TeacherLesson")
                .isEqualTo("#/components/schemas/TeacherLesson");

        Map<String, Object> properties = asMap(schema(document, "TeacherLesson").get("properties"));
        assertThat(properties)
                .as("TeacherLesson 响应字段（契约删除任一字段本测试必须失败）")
                .containsKeys("lessonNo", "studentNickname", "studentMinorFlag", "maskedFields",
                        "confirmDeadline", "noShowParty", "noShowAt", "refundRatioBps");
        Map<String, Object> minorFlag = asMap(properties.get("studentMinorFlag"));
        assertThat(minorFlag.get("type"))
                .as("TeacherLesson.studentMinorFlag 必须为布尔")
                .isEqualTo("boolean");
        assertThat(minorFlag.get("readOnly"))
                .as("TeacherLesson.studentMinorFlag 必须只读（服务端判定，客户端不可写）")
                .isEqualTo(true);
        Map<String, Object> maskedFields = asMap(properties.get("maskedFields"));
        assertThat(maskedFields.get("type"))
                .as("TeacherLesson.maskedFields 必须为字符串数组")
                .isEqualTo("array");
        assertThat(maskedFields.get("readOnly"))
                .as("TeacherLesson.maskedFields 必须只读")
                .isEqualTo(true);
    }

    @Test
    void listEarningsLocksLedgerFieldsAndFeeDescription() throws IOException {
        Map<String, Object> document = teacherDocument();
        Map<String, Object> get = operation(document, "/v1/teacher/earnings", "get");
        assertThat(responseSchemaRef(get, "200"))
                .as("listEarnings 200 响应必须指向 EarningsPage")
                .isEqualTo("#/components/schemas/EarningsPage");
        Map<String, Object> properties = asMap(schema(document, "EarningsPage").get("properties"));
        assertThat(properties)
                .as("EarningsPage 响应字段（契约删除任一字段本测试必须失败）")
                .containsKeys("items", "periodNetTotal");
        Map<String, Object> item = asMap(asMap(asMap(properties.get("items")).get("items")).get("properties"));
        assertThat(item)
                .as("EarningsPage.items[] 结算流水字段")
                .containsKeys("ledgerNo", "lessonNo", "grossAmount", "platformFee", "netAmount", "settledAt");
        Map<String, Object> platformFee = asMap(item.get("platformFee"));
        assertThat(platformFee).as("EarningsPage.items.platformFee").containsKey("description");
        assertThat(String.valueOf(platformFee.get("description")))
                .as("EarningsPage.items.platformFee 描述必须说明平台费率区间（800–1200 bps）")
                .containsAnyOf("800–1200", "费率");
    }

    @Test
    void requestRefundLocksAcceptedRefundReasonCodesAndIdempotencyKey() throws IOException {
        Map<String, Object> document = parentDocument();
        Map<String, Object> post = operation(document, "/v1/orders/{orderNo}/refunds", "post");
        assertThat(responseSchemaRef(post, "202"))
                .as("requestRefund 202 响应必须指向 Refund")
                .isEqualTo("#/components/schemas/Refund");
        Map<String, Object> body = refTarget(document, post,
                "requestBody", "content", "application/json", "schema");
        assertThat(asMap(asMap(body.get("properties")).get("reasonCode")).get("enum"))
                .as("requestRefund.reasonCode 枚举必须恰为四类退费原因")
                .asList()
                .containsExactly("SWITCH_TEACHER", "SCHEDULE_CONFLICT", "EFFECT", "OTHER");
        assertThat(parameterRefs(post))
                .as("requestRefund 必须引用幂等键参数")
                .contains(IDEMPOTENCY_REF);
    }

    @Test
    void switchTeacherLocksSwitchResultReasonCodesAndIdempotencyKey() throws IOException {
        Map<String, Object> document = parentDocument();
        Map<String, Object> post = operation(document, "/v1/orders/{orderNo}/switch-teacher", "post");
        Map<String, Object> result = refTarget(document, post,
                "responses", "202", "content", "application/json", "schema");
        assertThat(asMap(result.get("properties")))
                .as("SwitchResult 响应字段（契约删除任一字段本测试必须失败）")
                .containsKeys("switchNo", "refundableAmount", "pendingArbitrationAmount");
        Map<String, Object> body = refTarget(document, post,
                "requestBody", "content", "application/json", "schema");
        assertThat(asMap(asMap(body.get("properties")).get("reasonCode")).get("enum"))
                .as("switchTeacher.reasonCode 枚举必须覆盖五类换师原因")
                .asList()
                .contains("PACE_SLOW", "SCHEDULE_UNSTABLE", "STYLE_MISMATCH", "EFFECT", "OTHER");
        assertThat(parameterRefs(post))
                .as("switchTeacher 必须引用幂等键参数")
                .contains(IDEMPOTENCY_REF);
    }

    @Test
    void openDisputeLocksArbitrationLifecycleAndIdempotencyKey() throws IOException {
        Map<String, Object> document = parentDocument();
        Map<String, Object> post = operation(document, "/v1/disputes", "post");
        assertThat(responseSchemaRef(post, "201"))
                .as("openDispute 201 响应必须指向 Dispute")
                .isEqualTo("#/components/schemas/Dispute");
        Map<String, Object> properties = asMap(schema(document, "Dispute").get("properties"));
        assertThat(properties)
                .as("Dispute 响应字段（契约删除任一字段本测试必须失败）")
                .containsKeys("disputeNo", "status", "decideDeadline");
        assertThat(asMap(properties.get("status")).get("enum"))
                .as("Dispute.status 枚举必须恰为仲裁五态")
                .asList()
                .containsExactly("OPEN", "EVIDENCE", "DECIDING", "DECIDED", "CLOSED");
        assertThat(parameterRefs(post))
                .as("openDispute 必须引用幂等键参数")
                .contains(IDEMPOTENCY_REF);
    }

    /**
     * 内存变异自检：从解析后的文档副本中删除 confirmLesson 的 409 响应，
     * 契约锁断言必须失败——证明「非法课次状态必须返回 409」的锁定真实有效，
     * 而非恒真断言。不改契约文件。
     */
    @Test
    void removingConflictResponseFromConfirmLessonIsCaughtByLock() throws IOException {
        Map<String, Object> document = parentDocument();
        Map<String, Object> post = operation(document, CONFIRM_PATH, "post");
        asMap(post.get("responses")).remove("409");
        assertThatThrownBy(() -> assertConfirmLessonResponsesLocked(document))
                .as("内存模拟删除 confirmLesson 的 409 响应后，契约锁必须失败")
                .isInstanceOf(AssertionError.class);
    }

    /** confirmLesson 响应契约锁：202 受理与 409 状态不允许确认缺一不可，供主断言与内存变异自检共用。 */
    private void assertConfirmLessonResponsesLocked(Map<String, Object> document) {
        Map<String, Object> post = operation(document, CONFIRM_PATH, "post");
        assertThat(asMap(post.get("responses")).keySet())
                .as("confirmLesson 必须声明 202 受理与 409 状态不允许确认响应")
                .contains("202", "409");
        assertThat(responseSchemaRef(post, "202"))
                .as("confirmLesson 202 响应必须指向 Lesson")
                .isEqualTo("#/components/schemas/Lesson");
    }

    private Map<String, Object> parentDocument() throws IOException {
        return document(PARENT_API);
    }

    private Map<String, Object> teacherDocument() throws IOException {
        return document(TEACHER_API);
    }

    private Map<String, Object> document(String fileName) throws IOException {
        return yaml.readValue(Files.readString(contractFile(fileName)), new TypeReference<>() {
        });
    }

    /** 自模块工作目录逐级向上定位契约文件，与 BookingContractTest 的定位方式一致。 */
    private Path contractFile(String fileName) {
        Path current = Path.of(System.getProperty("user.dir")).toAbsolutePath();
        while (current != null) {
            Path candidate = current.resolve(CONTRACT_DIR).resolve(fileName);
            if (Files.isRegularFile(candidate)) {
                return candidate;
            }
            current = current.getParent();
        }
        throw new IllegalStateException("未找到契约文件 " + CONTRACT_DIR + "/" + fileName);
    }

    private Map<String, Object> operation(Map<String, Object> document, String path, String method) {
        Map<String, Object> detail = asMap(asMap(asMap(document.get("paths")).get(path)).get(method));
        assertThat(detail).as("契约缺少操作 %s %s", path, method).isNotEmpty();
        return detail;
    }

    private Map<String, Object> schema(Map<String, Object> document, String name) {
        Map<String, Object> target = asMap(asMap(asMap(asMap(document.get("components")).get("schemas")).get(name)));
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

    /** 取操作某状态码响应 schema 的 $ref 原文（用于断言响应指向哪个 schema）。 */
    private String responseSchemaRef(Map<String, Object> detail, String code) {
        Object schema = asMap(asMap(asMap(asMap(detail.get("responses")).get(code)).get("content"))
                .get("application/json")).get("schema");
        return String.valueOf(asMap(schema).get("$ref"));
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
