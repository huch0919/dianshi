package com.dianshi.api.contract;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.dataformat.yaml.YAMLFactory;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 002 移动端 T060：订阅消息端点契约锁定（schema 与错误码）。
 *
 * <p>控制器运行时行为由 {@code ops} 模块的 {@code SubscribeMessageServiceTest} 覆盖；
 * 本测试在契约文档层锁定字段与状态码，删除/放宽契约即失败。</p>
 */
class NotifyContractTest {

    private static final String CONTRACT_DIR = "specs/002-mobile-app-spec/contracts";
    private static final String MOBILE_API = "mobile-api.yaml";
    private static final String IDEMPOTENCY_REF = "#/components/parameters/IdempotencyKey";

    private final ObjectMapper yaml = new ObjectMapper(new YAMLFactory());

    @Test
    @DisplayName("订阅登记：POST 201 + 幂等键 + 409 重复票据；请求体只允许 eventType/bizRef")
    void registerSubscriptionLocksRequestAndResponses() throws IOException {
        Map<String, Object> document = document();
        Map<String, Object> post = operation(document, "/v1/notify/subscriptions", "post");

        assertThat(parameterRefs(post))
                .as("订阅登记必须声明幂等键参数")
                .contains(IDEMPOTENCY_REF);
        assertThat(asMap(post.get("responses")).keySet())
                .as("订阅登记必须声明 201/400/409")
                .contains("201", "400", "409");

        Map<String, Object> requestSchema = asMap(asMap(asMap(asMap(post.get("requestBody")).get("content"))
                .get("application/json")).get("schema"));
        Map<String, Object> createSchema = refTarget(document, requestSchema);
        assertThat(asList(createSchema.get("required")))
                .as("SubscribeGrantCreate.required 必须恰为 eventType")
                .containsExactly("eventType");
        assertThat(asMap(createSchema.get("properties")).keySet())
                .as("客户端 MUST NOT 传 templateId（模板由服务端按事件类型解析）")
                .containsExactlyInAnyOrder("eventType", "bizRef");
    }

    @Test
    @DisplayName("订阅查询：GET 200 返回 items；eventType 为可选过滤参数")
    void listSubscriptionsLocksResponseShape() throws IOException {
        Map<String, Object> document = document();
        Map<String, Object> get = operation(document, "/v1/notify/subscriptions", "get");

        Map<String, Object> schema = asMap(asMap(asMap(asMap(asMap(get.get("responses")).get("200")).get("content"))
                .get("application/json")).get("schema"));
        assertThat(asMap(schema.get("properties")).keySet()).as("响应必须为 {items:[...]}").containsExactly("items");
        assertThat(String.valueOf(asMap(asMap(asMap(schema.get("properties")).get("items")).get("items"))
                .get("$ref")))
                .as("items 必须指向 SubscribeGrantView")
                .isEqualTo("#/components/schemas/SubscribeGrantView");
    }

    @Test
    @DisplayName("事件类型与票据状态枚举锁定（与 subscribe_grant 白名单一致）")
    void eventAndStatusEnumsLocked() throws IOException {
        Map<String, Object> document = document();
        Map<String, Object> schemas = asMap(asMap(document.get("components")).get("schemas"));

        assertThat(asList(asMap(schemas.get("SubscribeEventType")).get("enum")))
                .as("事件类型白名单必须恰为四类")
                .containsExactly("LESSON_REMINDER", "CONFIRM_LESSON_NUDGE", "VERIFY_RESULT", "REFUND_PROGRESS");

        Map<String, Object> view = asMap(asMap(schemas.get("SubscribeGrantView")).get("properties"));
        assertThat(asList(asMap(view.get("status")).get("enum")))
                .as("票据状态必须恰为四态")
                .containsExactly("PENDING", "SENT", "FAILED", "EXPIRED");
        assertThat(view).containsKeys("grantNo", "eventType", "bizRef", "sentAt", "createdAt");
    }

    private Map<String, Object> document() throws IOException {
        return yaml.readValue(Files.readString(contractFile()), new TypeReference<>() {
        });
    }

    private Path contractFile() {
        Path current = Path.of(System.getProperty("user.dir")).toAbsolutePath();
        while (current != null) {
            Path candidate = current.resolve(CONTRACT_DIR).resolve(MOBILE_API);
            if (Files.isRegularFile(candidate)) {
                return candidate;
            }
            current = current.getParent();
        }
        throw new IllegalStateException("未找到契约文件 " + CONTRACT_DIR + "/" + MOBILE_API);
    }

    private Map<String, Object> operation(Map<String, Object> document, String path, String method) {
        Map<String, Object> detail = asMap(asMap(asMap(document.get("paths")).get(path)).get(method));
        assertThat(detail).as("契约缺少操作 %s %s", path, method).isNotEmpty();
        return detail;
    }

    private Map<String, Object> refTarget(Map<String, Object> document, Map<String, Object> node) {
        Object ref = node.get("$ref");
        assertThat(ref).as("期望 $ref 节点").isNotNull();
        Object current = document;
        for (String token : String.valueOf(ref).substring(2).split("/")) {
            current = asMap(current).get(token);
            assertThat(current).as("引用目标不存在：%s", ref).isNotNull();
        }
        return asMap(current);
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

    @SuppressWarnings("unchecked")
    private Map<String, Object> asMap(Object value) {
        return value instanceof Map<?, ?> map ? (Map<String, Object>) map : Map.of();
    }

    private List<Object> asList(Object value) {
        return value instanceof List<?> list ? (List<Object>) list : List.of();
    }
}
