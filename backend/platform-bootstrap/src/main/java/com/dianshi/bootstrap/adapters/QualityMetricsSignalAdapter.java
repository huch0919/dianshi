package com.dianshi.bootstrap.adapters;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;

import com.dianshi.ops.metrics.QualityMetricsSignalPort;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/**
 * 适配 ops 质量指标事实端口到 booking/settlement/ops 数据（T111）。
 * <p>仅执行聚合与编号清单查询；ops 侧服务只消费本端口结果。</p>
 */
@Component
public class QualityMetricsSignalAdapter implements QualityMetricsSignalPort {

    private static final List<String> PARTIES = List.of("GUARDIAN", "TEACHER", "PLATFORM");

    private final JdbcTemplate jdbcTemplate;
    private final JdbcTemplate settlementJdbcTemplate;

    public QualityMetricsSignalAdapter(
            JdbcTemplate jdbcTemplate,
            @Qualifier("settlementJdbcTemplate") JdbcTemplate settlementJdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
        this.settlementJdbcTemplate = settlementJdbcTemplate;
    }

    @Override
    public long paidOrders(Instant from, Instant to) {
        Long count = jdbcTemplate.queryForObject("""
                SELECT COUNT(*) FROM `order`
                WHERE paid_at IS NOT NULL AND created_at >= ? AND created_at < ?
                """, Long.class, Timestamp.from(from), Timestamp.from(to));
        return count == null ? 0 : count;
    }

    @Override
    public List<String> refundedOrderNos(Instant from, Instant to) {
        return settlementJdbcTemplate.queryForList("""
                SELECT DISTINCT order_no FROM refund_record
                WHERE order_no IS NOT NULL AND status IN ('PROCESSING', 'DONE')
                  AND created_at >= ? AND created_at < ?
                """, String.class, Timestamp.from(from), Timestamp.from(to));
    }

    @Override
    public long noShowCount(String party, Instant from, Instant to) {
        Long count = jdbcTemplate.queryForObject("""
                SELECT COUNT(*) FROM lesson
                WHERE no_show_party = ? AND no_show_at >= ? AND no_show_at < ?
                """, Long.class, party, Timestamp.from(from), Timestamp.from(to));
        return count == null ? 0 : count;
    }

    @Override
    public long attributableLessons(String party, Instant from, Instant to) {
        Long count = jdbcTemplate.queryForObject("""
                SELECT COUNT(*) FROM lesson
                WHERE scheduled_start >= ? AND scheduled_start < ?
                """, Long.class, Timestamp.from(from), Timestamp.from(to));
        return count == null ? 0 : count;
    }

    @Override
    public List<String> noShowLessonNos(String party, Instant from, Instant to) {
        return jdbcTemplate.queryForList("""
                SELECT lesson_no FROM lesson
                WHERE no_show_party = ? AND no_show_at >= ? AND no_show_at < ?
                ORDER BY lesson_no
                """, String.class, party, Timestamp.from(from), Timestamp.from(to));
    }

    @Override
    public List<String> disputeNos(Instant from, Instant to) {
        return jdbcTemplate.queryForList("""
                SELECT dispute_no FROM dispute
                WHERE created_at >= ? AND created_at < ?
                ORDER BY dispute_no
                """, String.class, Timestamp.from(from), Timestamp.from(to));
    }

    @Override
    public long completedOrders(Instant from, Instant to) {
        Long count = jdbcTemplate.queryForObject("""
                SELECT COUNT(*) FROM `order`
                WHERE status = 'COMPLETED' AND created_at >= ? AND created_at < ?
                """, Long.class, Timestamp.from(from), Timestamp.from(to));
        return count == null ? 0 : count;
    }

    @Override
    public long finishedLessons(Instant from, Instant to) {
        Long count = jdbcTemplate.queryForObject("""
                SELECT COUNT(*) FROM lesson
                WHERE status IN ('PENDING_CONFIRM', 'CONFIRMED', 'SETTLED', 'PENDING_ARBITRATION')
                  AND scheduled_start >= ? AND scheduled_start < ?
                """, Long.class, Timestamp.from(from), Timestamp.from(to));
        return count == null ? 0 : count;
    }

    @Override
    public List<String> firstConfirmSuccessLessonNos(Instant from, Instant to) {
        return jdbcTemplate.queryForList("""
                SELECT lesson_no FROM lesson
                WHERE status IN ('CONFIRMED', 'SETTLED')
                  AND confirmed_at IS NOT NULL AND confirm_deadline IS NOT NULL
                  AND confirmed_at <= confirm_deadline
                  AND scheduled_start >= ? AND scheduled_start < ?
                ORDER BY lesson_no
                """, String.class, Timestamp.from(from), Timestamp.from(to));
    }

    @Override
    public List<String> noShowParties() {
        return PARTIES;
    }
}
