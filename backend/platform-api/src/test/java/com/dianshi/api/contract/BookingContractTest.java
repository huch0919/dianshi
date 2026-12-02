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
 * 试课、下单与退款契约锁定测试（T040）：锁定 parent-api.yaml 中试课预约（bookTrial 请求五要素与
 * 409 时段冲突 / 优惠已用）、试课状态机（Trial）、三方评价（ReviewCreate、FourDimensionScores 1–5 分、
 * Review.weightBps）、首课不满意退款与订单退费（Refund 及幂等键）、课时包下单（createOrder 请求、
 * packageLessons 1–200、platformFeeBps 800–1200 越界即非法）、订单状态机与托管流水（Order）、
 * 订单详情（OrderDetail）、消课确认（confirmLesson、Lesson 全生命周期与爽约认定字段）、
 * 换师（SwitchResult）与争议仲裁（Dispute）的字段契约。契约删除任何被锁定字段或放宽
 * platformFeeBps 边界都会让本测试失败，从而在 contract-check 步骤拦下破坏契约的提交。
 */
class BookingContractTest {

    private static final String CONTRACT_DIR = "specs/001-baseline-platform-spec/contracts";
    private static final String PARENT_API = "parent-api.yaml";
    private static final String IDEMPOTENCY_REF = "#/components/parameters/IdempotencyKey";

    private final ObjectMapper yaml = new ObjectMapper(new YAMLFactory());

    @Test
    void bookTrialLocksRequestRequiredAndConflictResponses() throws IOException {
        Map<String, Object> document = document();
        Map<String, Object> post = operation(document, "/v1/trials", "post");

        Map<String, Object> createSchema = refTarget(document, post,
                "requestBody", "content", "application/json", "schema");
        assertThat(createSchema.get("required"))
                .as("bookTrial 请求 required 必须恰为五要素")
                .asList()
                .containsExactly("demandNo", "teacherNo", "startAt", "endAt", "mode");

        assertThat(responseSchemaRef(post, "201"))
                .as("bookTrial 201 响应必须指向 Trial")
                .isEqualTo("#/components/schemas/Trial");
        assertThat(asMap(post.get("responses")).keySet())
                .as("bookTrial 必须声明 409 时段冲突或试课优惠已使用响应")
                .contains("409");
    }

    @Test
    void trialSchemaLocksStatusEnumAndScheduleFields() throws IOException {
        Map<String, Object> document = document();
        Map<String, Object> trial = schema(document, "Trial");
        Map<String, Object> properties = asMap(trial.get("properties"));
        assertThat(properties)
                .as("Trial 响应字段（契约删除任一字段本测试必须失败）")
                .containsKeys("trialNo", "status", "price", "startAt", "endAt");
        assertThat(asMap(properties.get("status")).get("enum"))
                .as("Trial.status 枚举必须恰为七态（含双方爽约与退款态）")
                .asList()
                .containsExactly("BOOKED", "STARTED", "COMPLETED", "CANCELED",
                        "NO_SHOW_TEACHER", "NO_SHOW_GUARDIAN", "REFUNDED");
    }

    @Test
    void reviewTrialLocksReviewerRolesFourDimensionScoresAndReviewResponse() throws IOException {
        Map<String, Object> document = document();
        Map<String, Object> post = operation(document, "/v1/trials/{trialNo}/reviews", "post");

        Map<String, Object> createSchema = refTarget(document, post,
                "requestBody", "content", "application/json", "schema");
        assertThat(createSchema.get("required"))
                .as("ReviewCreate.required 必须恰为评价角色与四维评分")
                .asList()
                .containsExactly("reviewerRole", "scores");
        assertThat(asMap(asMap(createSchema.get("properties")).get("reviewerRole")).get("enum"))
                .as("ReviewCreate.reviewerRole 枚举必须恰为三方评价角色")
                .asList()
                .containsExactly("GUARDIAN", "STUDENT", "TEACHER");

        Map<String, Object> scores = refTarget(document, createSchema, "properties", "scores");
        assertThat(scores.get("required"))
                .as("FourDimensionScores.required 必须恰为四维")
                .asList()
                .containsExactly("clarity", "patience", "effectiveness", "punctuality");
        for (String dimension : List.of("clarity", "patience", "effectiveness", "punctuality")) {
            Map<String, Object> property = asMap(asMap(scores.get("properties")).get(dimension));
            assertThat(property.get("type"))
                    .as("FourDimensionScores.%s 必须为整数评分", dimension)
                    .isEqualTo("integer");
            assertThat(property.get("minimum"))
                    .as("FourDimensionScores.%s 下限必须为 1", dimension)
                    .isEqualTo(1);
            assertThat(property.get("maximum"))
                    .as("FourDimensionScores.%s 上限必须为 5", dimension)
                    .isEqualTo(5);
        }

        assertThat(responseSchemaRef(post, "201"))
                .as("reviewTrial 201 响应必须指向 Review")
                .isEqualTo("#/components/schemas/Review");
        assertThat(asMap(schema(document, "Review").get("properties")))
                .as("Review 响应字段（含四维加权权重 weightBps）")
                .containsKeys("reviewNo", "reviewerRole", "weightBps", "proxyFlag", "createdAt");
    }

    @Test
    void refundTrialLocksAcceptedRefundResponse() throws IOException {
        Map<String, Object> document = document();
        Map<String, Object> post = operation(document, "/v1/trials/{trialNo}/refund", "post");

        assertThat(responseSchemaRef(post, "202"))
                .as("refundTrial 202 响应必须指向 Refund")
                .isEqualTo("#/components/schemas/Refund");
        Map<String, Object> refund = schema(document, "Refund");
        assertThat(asMap(refund.get("properties")))
                .as("Refund 响应字段（契约删除任一字段本测试必须失败）")
                .containsKeys("refundNo", "amount", "status", "expectedArrivalDays");
        assertThat(asMap(asMap(refund.get("properties")).get("status")).get("enum"))
                .as("Refund.status 枚举必须恰为四态")
                .asList()
                .containsExactly("CREATED", "PROCESSING", "DONE", "FAILED");
    }

    @Test
    void requestRefundLocksAcceptedRefundResponse() throws IOException {
        Map<String, Object> document = document();
        Map<String, Object> post = operation(document, "/v1/orders/{orderNo}/refunds", "post");
        assertThat(responseSchemaRef(post, "202"))
                .as("requestRefund 202 响应必须指向 Refund")
                .isEqualTo("#/components/schemas/Refund");
    }

    @Test
    void createOrderLocksRequestRequiredPackageBoundsAndPriceConflict() throws IOException {
        Map<String, Object> document = document();
        Map<String, Object> post = operation(document, "/v1/orders", "post");

        Map<String, Object> createSchema = refTarget(document, post,
                "requestBody", "content", "application/json", "schema");
        assertThat(createSchema.get("required"))
                .as("createOrder 请求 required 必须恰为三项")
                .asList()
                .containsExactly("demandNo", "teacherNo", "packageLessons");
        Map<String, Object> packageLessons = asMap(asMap(createSchema.get("properties")).get("packageLessons"));
        assertThat(packageLessons.get("minimum"))
                .as("createOrder.packageLessons 至少 1 节")
                .isEqualTo(1);
        assertThat(packageLessons.get("maximum"))
                .as("createOrder.packageLessons 至多 200 节")
                .isEqualTo(200);

        assertThat(responseSchemaRef(post, "201"))
                .as("createOrder 201 响应必须指向 Order")
                .isEqualTo("#/components/schemas/Order");
        assertOrderPlatformFeeLocked(document);

        assertThat(asMap(post.get("responses")).keySet())
                .as("createOrder 必须声明 409 价格已变化或教师不可接单响应")
                .contains("409");
    }

    @Test
    void orderSchemaLocksStatusEnumEscrowFieldsAndFeeBounds() throws IOException {
        Map<String, Object> document = document();
        Map<String, Object> order = schema(document, "Order");
        Map<String, Object> properties = asMap(order.get("properties"));
        assertThat(properties)
                .as("Order 响应字段（契约删除任一字段本测试必须失败）")
                .containsKeys("orderNo", "packageLessons", "unitPrice", "totalAmount",
                        "platformFeeBps", "escrowTxnNo");
        assertThat(asMap(properties.get("status")).get("enum"))
                .as("Order.status 枚举必须恰为八态（下单到退款关闭全生命周期）")
                .asList()
                .containsExactly("CREATED", "PAID", "IN_ESCROW", "PARTIALLY_CONSUMED",
                        "COMPLETED", "REFUNDING", "REFUNDED", "CLOSED");
        assertThat(asMap(properties.get("escrowTxnNo")).get("nullable"))
                .as("Order.escrowTxnNo 必须允许为 null（托管流水生成前无值）")
                .isEqualTo(true);
        assertOrderPlatformFeeLocked(document);
    }

    @Test
    void getOrderLocksOrderDetailWithLessons() throws IOException {
        Map<String, Object> document = document();
        Map<String, Object> get = operation(document, "/v1/orders/{orderNo}", "get");
        Map<String, Object> detail = refTarget(document, get,
                "responses", "200", "content", "application/json", "schema");
        List<Object> allOf = asList(detail.get("allOf"));
        assertThat(String.valueOf(asMap(allOf.get(0)).get("$ref")))
                .as("OrderDetail 必须扩展 Order")
                .isEqualTo("#/components/schemas/Order");
        Map<String, Object> properties = asMap(asMap(allOf.get(1)).get("properties"));
        assertThat(properties)
                .as("OrderDetail 扩展字段")
                .containsKeys("consumedLessons", "remainingLessons", "pendingArbitrationLessons", "lessons");
        assertThat(String.valueOf(asMap(asMap(properties.get("lessons")).get("items")).get("$ref")))
                .as("OrderDetail.lessons.items 必须指向 Lesson")
                .isEqualTo("#/components/schemas/Lesson");
    }

    @Test
    void confirmLessonLocksResponsesAndLessonLifecycle() throws IOException {
        Map<String, Object> document = document();
        Map<String, Object> post = operation(document, "/v1/orders/{orderNo}/lessons/{lessonNo}/confirm", "post");
        assertThat(asMap(post.get("responses")).keySet())
                .as("confirmLesson 必须声明 202 受理与 409 状态不允许确认响应")
                .contains("202", "409");
        assertThat(responseSchemaRef(post, "202"))
                .as("confirmLesson 202 响应必须指向 Lesson")
                .isEqualTo("#/components/schemas/Lesson");

        Map<String, Object> lesson = schema(document, "Lesson");
        Map<String, Object> properties = asMap(lesson.get("properties"));
        assertThat(properties)
                .as("Lesson 响应字段（契约删除任一字段本测试必须失败）")
                .containsKeys("lessonNo", "seqNo", "status", "scheduledStart", "confirmDeadline",
                        "noShowParty", "noShowAt", "refundRatioBps");
        assertThat(asMap(properties.get("status")).get("enum"))
                .as("Lesson.status 枚举必须覆盖课次全生命周期八态")
                .asList()
                .contains("SCHEDULED", "STARTED", "FINISHED", "PENDING_CONFIRM",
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
    void switchTeacherLocksAcceptedSwitchResult() throws IOException {
        Map<String, Object> document = document();
        Map<String, Object> post = operation(document, "/v1/orders/{orderNo}/switch-teacher", "post");
        Map<String, Object> result = refTarget(document, post,
                "responses", "202", "content", "application/json", "schema");
        assertThat(asMap(result.get("properties")))
                .as("SwitchResult 响应字段")
                .containsKeys("switchNo", "refundableAmount", "pendingArbitrationAmount");
    }

    @Test
    void openDisputeLocksArbitrationLifecycleEnum() throws IOException {
        Map<String, Object> document = document();
        Map<String, Object> post = operation(document, "/v1/disputes", "post");
        assertThat(responseSchemaRef(post, "201"))
                .as("openDispute 201 响应必须指向 Dispute")
                .isEqualTo("#/components/schemas/Dispute");
        Map<String, Object> dispute = schema(document, "Dispute");
        assertThat(asMap(dispute.get("properties")))
                .as("Dispute 响应字段")
                .containsKeys("disputeNo", "status", "decideDeadline");
        assertThat(asMap(asMap(dispute.get("properties")).get("status")).get("enum"))
                .as("Dispute.status 枚举必须恰为仲裁五态")
                .asList()
                .containsExactly("OPEN", "EVIDENCE", "DECIDING", "DECIDED", "CLOSED");
    }

    @Test
    void refundAndOrderWriteOperationsReferenceIdempotencyKey() throws IOException {
        Map<String, Object> document = document();
        assertThat(parameterRefs(operation(document, "/v1/trials/{trialNo}/refund", "post")))
                .as("refundTrial 必须引用幂等键参数")
                .contains(IDEMPOTENCY_REF);
        assertThat(parameterRefs(operation(document, "/v1/orders", "post")))
                .as("createOrder 必须引用幂等键参数")
                .contains(IDEMPOTENCY_REF);
    }

    /**
     * 内存变异自检：在解析后的文档副本中放宽 Order.platformFeeBps 下限（800 → 799），
     * 契约锁断言必须失败——证明「平台费率越界契约即非法」的锁定真实有效，
     * 而非恒真断言。不改契约文件。
     */
    @Test
    void relaxingPlatformFeeLowerBoundIsCaughtByLock() throws IOException {
        Map<String, Object> document = document();
        Map<String, Object> order = schema(document, "Order");
        asMap(asMap(order.get("properties")).get("platformFeeBps")).put("minimum", 799);
        assertThatThrownBy(() -> assertOrderPlatformFeeLocked(document))
                .as("内存模拟放宽 platformFeeBps 下限后，契约锁必须失败")
                .isInstanceOf(AssertionError.class);
    }

    /** Order.platformFeeBps 契约锁：下限 800、上限 1200，供主断言与内存变异自检共用。 */
    private void assertOrderPlatformFeeLocked(Map<String, Object> document) {
        Map<String, Object> fee = asMap(asMap(asMap(schema(document, "Order").get("properties")).get("platformFeeBps")));
        assertThat(fee.get("minimum"))
                .as("Order.platformFeeBps 下限必须为 800（低于 8% 的平台费率契约即非法）")
                .isEqualTo(800);
        assertThat(fee.get("maximum"))
                .as("Order.platformFeeBps 上限必须为 1200（高于 12% 的平台费率契约即非法）")
                .isEqualTo(1200);
    }

    private Map<String, Object> document() throws IOException {
        return yaml.readValue(Files.readString(contractFile()), new TypeReference<>() {
        });
    }

    /** 自模块工作目录逐级向上定位契约文件，与 MatchingContractTest 的定位方式一致。 */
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
