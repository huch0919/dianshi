package com.dianshi.bootstrap.adapters;

import java.util.Optional;

import com.dianshi.ops.notify.NotifyAudiencePort;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/**
 * 订阅消息接收人适配（002 移动端 T054/T055/T058）：微信绑定与业务引用 → 接收人账户。
 *
 * <p>ops 不依赖 identity/catalog/booking（架构边界），openid、accountNo 以及
 * 订单/试课/课次到家长、课次到教师的解析集中在此适配层（只读 JdbcTemplate）。</p>
 */
@Component
public class WechatNotifyAudienceAdapter implements NotifyAudiencePort {

    private final JdbcTemplate jdbcTemplate;

    public WechatNotifyAudienceAdapter(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    @Override
    public Optional<String> findOpenidByAccountId(long accountId) {
        return jdbcTemplate.query("""
                SELECT openid FROM wechat_binding WHERE account_id = ? AND status = 'ACTIVE' LIMIT 1
                """, (rs, rowNum) -> rs.getString("openid"), accountId).stream().findFirst();
    }

    @Override
    public Optional<String> findAccountNo(long accountId) {
        return jdbcTemplate.query(
                "SELECT account_no FROM account WHERE id = ? LIMIT 1",
                (rs, rowNum) -> rs.getString("account_no"), accountId).stream().findFirst();
    }

    @Override
    public Optional<Long> findGuardianAccountIdByOrderNo(String orderNo) {
        return jdbcTemplate.query("""
                SELECT guardian_account_id FROM `order` WHERE order_no = ? LIMIT 1
                """, (rs, rowNum) -> rs.getLong("guardian_account_id"), orderNo).stream().findFirst();
    }

    @Override
    public Optional<Long> findGuardianAccountIdByTrialNo(String trialNo) {
        return jdbcTemplate.query("""
                SELECT s.guardian_account_id
                FROM trial_lesson t
                JOIN student_profile s ON s.id = t.student_id
                WHERE t.trial_no = ?
                LIMIT 1
                """, (rs, rowNum) -> rs.getLong("guardian_account_id"), trialNo).stream().findFirst();
    }

    @Override
    public Optional<Long> findGuardianAccountIdByLessonNo(String lessonNo) {
        return jdbcTemplate.query("""
                SELECT o.guardian_account_id
                FROM lesson l
                JOIN `order` o ON o.order_no = l.order_no
                WHERE l.lesson_no = ?
                LIMIT 1
                """, (rs, rowNum) -> rs.getLong("guardian_account_id"), lessonNo).stream().findFirst();
    }

    @Override
    public Optional<Long> findTeacherAccountIdByLessonNo(String lessonNo) {
        return jdbcTemplate.query("""
                SELECT t.account_id
                FROM lesson l
                JOIN teacher t ON t.id = l.teacher_id
                WHERE l.lesson_no = ?
                LIMIT 1
                """, (rs, rowNum) -> rs.getLong("account_id"), lessonNo).stream().findFirst();
    }
}
