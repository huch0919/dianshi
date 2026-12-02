package com.dianshi.matching.recall;

/**
 * 空壳子类：surefire 默认 includes 只拾取 *Test 命名的类，而 *IT 约定由 failsafe 执行；
 * 本项目未启用 failsafe，故以该子类继承 {@link EsTeacherRecallIT}，
 * 使集成测试用例随 {@code mvn test} 一并执行（用例逻辑全部在父类中，受 CI_ES_HOST 门控）。
 */
class EsTeacherRecallTest extends EsTeacherRecallIT {
}
