package com.dianshi.settlement.ledger;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * T053 静态扫描断言：settlement 模块（资金上下文）不得直接读写业务库的 order / lesson 表，
 * 只能经 SettlementPort 与事件与 booking 交互（plan D15 模块边界）。
 * 扫描全部 main 源码中的 SQL 文本，命中 {@code FROM/INTO/UPDATE/JOIN order|lesson} 即失败。
 * 列名如 order_no / lesson_no 因下划线属于单词字符，不会被 \b 边界误伤。
 */
class SettlementTableIsolationTest {

    private static final Pattern CROSS_TABLE_SQL = Pattern.compile(
            "(?i)\\b(from|into|update|join|delete\\s+from)\\s+`?(order|lesson)`?\\b");

    @Test
    void settlementMustNotQueryOrderOrLessonTables() throws IOException {
        List<String> violations;
        try (Stream<Path> files = Files.walk(Path.of("src/main/java"))) {
            violations = files
                    .filter(path -> path.toString().endsWith(".java"))
                    .<String>mapMulti((path, sink) -> {
                        try {
                            Matcher matcher = CROSS_TABLE_SQL.matcher(Files.readString(path));
                            while (matcher.find()) {
                                sink.accept(path + " -> " + matcher.group());
                            }
                        } catch (IOException ex) {
                            throw new IllegalStateException(ex);
                        }
                    })
                    .toList();
        }
        assertThat(violations)
                .as("settlement 模块出现对 order/lesson 表的 SQL（应改经 SettlementPort / MQ 事件）")
                .isEmpty();
    }
}
