package com.dianshi.ops.export;

import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Parameter;

import javax.sql.DataSource;

import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.config.BeanDefinition;
import org.springframework.context.annotation.ClassPathScanningCandidateComponentProvider;
import org.springframework.core.type.filter.AnnotationTypeFilter;
import org.springframework.stereotype.Component;
import jakarta.annotation.PostConstruct;

/**
 * ops 数据源边界启动期断言（T090，plan D16）：
 * ops 只能使用默认 {@code JdbcTemplate}（运营自有表），不得注入
 * {@code settlementJdbcTemplate}/{@code piiJdbcTemplate} 等业务库数据源。
 * <p>扫描 {@code com.dianshi.ops} 下所有 Spring 组件，发现 {@link DataSource} 字段或
 * {@link Qualifier} 指向非默认数据源即启动失败。</p>
 */
@Component
public class OpsDataSourceGuard {

    private static final String OPS_PACKAGE = "com.dianshi.ops";

    @PostConstruct
    public void assertNoBusinessDataSourceWiring() {
        scan();
    }

    /** 执行扫描；违反边界抛 {@link IllegalStateException}。 */
    public void scan() {
        ClassPathScanningCandidateComponentProvider scanner =
                new ClassPathScanningCandidateComponentProvider(false);
        scanner.addIncludeFilter(new AnnotationTypeFilter(org.springframework.stereotype.Component.class));
        for (BeanDefinition definition : scanner.findCandidateComponents(OPS_PACKAGE)) {
            Class<?> type = load(definition.getBeanClassName());
            assertNoDataSourceField(type);
            for (Constructor<?> constructor : type.getDeclaredConstructors()) {
                assertNoBusinessQualifier(type, constructor.getParameters());
            }
        }
    }

    private static void assertNoDataSourceField(Class<?> type) {
        for (Field field : type.getDeclaredFields()) {
            if (DataSource.class.isAssignableFrom(field.getType())) {
                throw new IllegalStateException("ops 不得直接持有 DataSource：" + type.getName());
            }
        }
    }

    private static void assertNoBusinessQualifier(Class<?> type, Parameter[] parameters) {
        for (Parameter parameter : parameters) {
            if (DataSource.class.isAssignableFrom(parameter.getType())) {
                throw new IllegalStateException("ops 不得直接持有 DataSource：" + type.getName());
            }
            Qualifier qualifier = parameter.getAnnotation(Qualifier.class);
            if (qualifier != null && !"jdbcTemplate".equals(qualifier.value())) {
                throw new IllegalStateException("ops 不得注入业务库限定数据源："
                        + type.getName() + " -> " + qualifier.value());
            }
        }
    }

    private static Class<?> load(String className) {
        try {
            return Class.forName(className);
        } catch (ClassNotFoundException ex) {
            throw new IllegalStateException("无法加载 ops 组件：" + className, ex);
        }
    }
}
