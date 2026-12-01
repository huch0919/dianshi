package com.dianshi.arch;

import com.tngtech.archunit.base.DescribedPredicate;
import com.tngtech.archunit.core.domain.JavaClass;
import com.tngtech.archunit.core.importer.ImportOption;
import com.tngtech.archunit.junit.AnalyzeClasses;
import com.tngtech.archunit.junit.ArchTest;
import com.tngtech.archunit.lang.ArchRule;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;

/**
 * 模块依赖方向断言（plan「模块边界与依赖方向」/ D2 / D15 / D16）。
 * <p>
 * 违规注入自检方式：在对应模块临时添加一条被禁止的 import/依赖，运行
 * {@code mvn -pl platform-common test -Dtest=ModuleBoundaryTest} 必须失败后还原。
 */
@AnalyzeClasses(packages = "com.dianshi", importOptions = ImportOption.DoNotIncludeTests.class)
public class ModuleBoundaryTest {

    private static final String[] BUSINESS_MODULES = {
            "com.dianshi.identity..",
            "com.dianshi.catalog..",
            "com.dianshi.demand..",
            "com.dianshi.matching..",
            "com.dianshi.booking..",
            "com.dianshi.reputation..",
            "com.dianshi.safety..",
            "com.dianshi.ops.."
    };

    @ArchTest
    static final ArchRule matching_must_not_depend_on_settlement =
            noClasses().that().resideInAPackage("com.dianshi.matching..")
                    .should().dependOnClassesThat().resideInAPackage("com.dianshi.settlement..");

    @ArchTest
    static final ArchRule settlement_must_not_depend_on_business_repositories =
            noClasses().that().resideInAPackage("com.dianshi.settlement..")
                    .should().dependOnClassesThat(
                            DescribedPredicate.describe(
                                    "位于其他业务模块且以 Repository 结尾的类",
                                    (JavaClass type) -> type.getSimpleName().endsWith("Repository")
                                            && !type.getPackageName().startsWith("com.dianshi.settlement")
                                            && (type.getPackageName().startsWith("com.dianshi."))));

    /**
     * 三数据源只在 bootstrap 装配；业务模块若依赖 bootstrap 就具备直连 ds_settlement 的能力，
     * 因此以「业务模块不得依赖 bootstrap」作为数据源隔离的可断言边界。
     */
    @ArchTest
    static final ArchRule business_modules_must_not_reference_settlement_datasource =
            noClasses().that().resideInAnyPackage(BUSINESS_MODULES)
                    .should().dependOnClassesThat().resideInAPackage("com.dianshi.bootstrap..");

    @ArchTest
    static final ArchRule catalog_demand_reputation_must_not_depend_on_other_domain_repositories =
            noClasses().that().resideInAnyPackage("com.dianshi.catalog..", "com.dianshi.demand..", "com.dianshi.reputation..")
                    .should().dependOnClassesThat(
                            DescribedPredicate.describe(
                                    "他域 Repository",
                                    (JavaClass type) -> type.getSimpleName().endsWith("Repository")
                                            && !type.getPackageName().startsWith("com.dianshi.catalog")
                                            && !type.getPackageName().startsWith("com.dianshi.demand")
                                            && !type.getPackageName().startsWith("com.dianshi.reputation")));

    @ArchTest
    static final ArchRule ops_must_not_depend_on_business_module_internals =
            noClasses().that().resideInAPackage("com.dianshi.ops..")
                    .should().dependOnClassesThat().resideInAnyPackage(BUSINESS_MODULES);
}
