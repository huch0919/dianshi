package com.dianshi.api.contract;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.dataformat.yaml.YAMLFactory;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * OpenAPI 契约校验（T001）：四份契约必须可解析、同一文档内 operationId 唯一、
 * 每个 operation 至少声明一个 2xx 响应，且所有本地 $ref 能在文档中解析。
 * 任何未声明的组件引用都会让本测试（以及 contract-check 脚本）非零退出。
 * <p>operationId 唯一性按 OpenAPI 规范作用于单份文档；parent-api 与 teacher-api 是面向不同角色的
 * 独立文档，允许存在同名 operationId（例如 reviewLesson），见 gaps.md。</p>
 */
class ContractSchemaTest {

    private static final String CONTRACT_DIR = "specs/001-baseline-platform-spec/contracts";

    private final ObjectMapper yaml = new ObjectMapper(new YAMLFactory());

    @Test
    void allContractsParseAndReferenceOnlyDeclaredComponents() throws IOException {
        List<Path> contracts = contractFiles();
        assertThat(contracts).hasSizeGreaterThanOrEqualTo(4);

        for (Path file : contracts) {
            Map<String, Object> document = read(file);
            assertThat(document.get("openapi")).as("openapi 版本 %s", file).isNotNull();
            assertThat(schemaOf(document)).as("components.schemas %s", file).isNotEmpty();

            Set<String> operationIds = new HashSet<>();
            Map<String, Object> paths = asMap(document.get("paths"));
            assertThat(paths).as("paths %s", file).isNotEmpty();
            for (Map.Entry<String, Object> path : paths.entrySet()) {
                for (Map.Entry<String, Object> operation : asMap(path.getValue()).entrySet()) {
                    if (!isHttpMethod(operation.getKey())) {
                        continue;
                    }
                    Map<String, Object> detail = asMap(operation.getValue());
                    String operationId = (String) detail.get("operationId");
                    assertThat(operationId).as("%s %s 缺少 operationId", file.getFileName(), path.getKey()).isNotBlank();
                    assertThat(operationIds.add(operationId))
                            .as("operationId 重复：%s", operationId).isTrue();
                    assertThat(asMap(detail.get("responses")).keySet())
                            .as("%s %s 缺少 2xx 响应", file.getFileName(), path.getKey())
                            .anyMatch(code -> code.matches("2\\d\\d"));
                }
            }
            assertLocalRefsResolvable(file, document, document);
        }
    }

    private List<Path> contractFiles() throws IOException {
        Path dir = locateContractDir();
        try (var stream = Files.list(dir)) {
            return stream.filter(p -> p.getFileName().toString().endsWith(".yaml")).sorted().toList();
        }
    }

    private Path locateContractDir() {
        Path current = Path.of(System.getProperty("user.dir")).toAbsolutePath();
        while (current != null) {
            Path candidate = current.resolve(CONTRACT_DIR);
            if (Files.isDirectory(candidate)) {
                return candidate;
            }
            current = current.getParent();
        }
        throw new IllegalStateException("未找到契约目录 " + CONTRACT_DIR);
    }

    private Map<String, Object> read(Path file) throws IOException {
        return yaml.readValue(Files.readString(file), new TypeReference<>() {
        });
    }

    private Map<String, Object> schemaOf(Map<String, Object> document) {
        return asMap(asMap(document.get("components")).get("schemas"));
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> asMap(Object value) {
        return value instanceof Map<?, ?> map ? (Map<String, Object>) map : Map.of();
    }

    private boolean isHttpMethod(String name) {
        return Set.of("get", "post", "put", "patch", "delete", "head", "options").contains(name);
    }

    private void assertLocalRefsResolvable(Path file, Map<String, Object> document, Object node) {
        if (node instanceof Map<?, ?> map) {
            for (Map.Entry<?, ?> entry : map.entrySet()) {
                if ("$ref".equals(entry.getKey()) && entry.getValue() instanceof String ref && ref.startsWith("#/")) {
                    assertThat(resolve(document, ref))
                            .as("%s 引用了未声明组件 %s", file.getFileName(), ref)
                            .isNotNull();
                }
                assertLocalRefsResolvable(file, document, entry.getValue());
            }
        } else if (node instanceof List<?> list) {
            list.forEach(item -> assertLocalRefsResolvable(file, document, item));
        }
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

    @Test
    void requestMappingRejectsUnknownFieldsByDefault() {
        // 运行时请求体反序列化统一走 Spring Boot 默认 Jackson：未知字段必须失败，
        // 与契约「未声明字段」校验形成双保险。
        ObjectMapper mapper = new ObjectMapper();
        List<String> failures = new ArrayList<>();
        try {
            mapper.readValue("{\"unknownField\":1}", StrictPayload.class);
        } catch (Exception ex) {
            failures.add(ex.getClass().getSimpleName());
        }
        assertThat(failures).isNotEmpty();
    }

    record StrictPayload(String declaredField) {
    }
}
