package com.dianshi.ops.notify;

import java.util.Optional;

/**
 * 订阅消息接收人解析端口（002 移动端 T054/T058）。
 *
 * <p>ops 按架构约束不得依赖 identity/catalog/booking，故 openid、accountNo 与
 * 「订单/课次/试课 → 接收人账户」的解析全部由 bootstrap 适配后经本端口注入；
 * 解析不到时返回 empty，调用方按「未绑定/无接收人」静默跳过（FR-115）。</p>
 */
public interface NotifyAudiencePort {

    /** 账号当前 ACTIVE 绑定的微信 openid；未绑定时返回 empty（该用户收不到订阅消息，属正常）。 */
    Optional<String> findOpenidByAccountId(long accountId);

    /** 账号编号（订阅消息 Redis 去重键用）；账号不存在时返回 empty。 */
    Optional<String> findAccountNo(long accountId);

    /** 订单 → 家长账户（正课退款进展事件）。 */
    Optional<Long> findGuardianAccountIdByOrderNo(String orderNo);

    /** 试课 → 家长账户（试课退款事件可能只带 trialNo）。 */
    Optional<Long> findGuardianAccountIdByTrialNo(String trialNo);

    /** 课次 → 家长账户（经 lesson.order_no 关联订单的 guardian_account_id）。 */
    Optional<Long> findGuardianAccountIdByLessonNo(String lessonNo);

    /** 课次 → 教师账户（经 lesson.teacher_id 关联教师档案的 account_id）。 */
    Optional<Long> findTeacherAccountIdByLessonNo(String lessonNo);
}
