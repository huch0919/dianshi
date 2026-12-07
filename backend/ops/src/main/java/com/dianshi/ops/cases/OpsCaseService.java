package com.dianshi.ops.cases;

import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.Optional;
import java.util.concurrent.ThreadLocalRandom;

import com.dianshi.settlement.port.CompensationTodoPort;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.jdbc.support.KeyHolder;
import org.springframework.stereotype.Service;

/**
 * 运营工单服务（T112）：退款连续失败达到阈值后生成人工补偿工单。
 * <p>
 * 包名取 {@code com.dianshi.ops.cases}：{@code case} 为 Java 保留字，任务书中的
 * {@code ops/case} 路径无法编译，按最近语义改名（唯一可行变体）。
 * </p>
 * <ul>
 *   <li>幂等：同 refundNo + 类型存在未关闭工单时返回既有工单号，不重复补单；</li>
 *   <li>SLA：默认 24 小时截止（{@code dianshi.ops.case-sla-hours}），写入 sla_deadline；</li>
 *   <li>本类实现 settlement 的 {@link CompensationTodoPort}，settlement 不直连运营库。</li>
 * </ul>
 */
@Service
public class OpsCaseService implements CompensationTodoPort {

    public static final String TYPE_REFUND_COMPENSATION = "REFUND_COMPENSATION";

    private final JdbcTemplate jdbcTemplate;
    private final long slaHours;

    public OpsCaseService(JdbcTemplate jdbcTemplate,
                          @org.springframework.beans.factory.annotation.Value(
                                  "${dianshi.ops.case-sla-hours:24}") long slaHours) {
        this.jdbcTemplate = jdbcTemplate;
        this.slaHours = slaHours;
    }

    @Override
    public String openRefundCompensation(String refundNo, String failCode) {
        return openCase(TYPE_REFUND_COMPENSATION, refundNo, failCode);
    }

    /** 创建（或复用未关闭的）运营工单，返回工单号。 */
    public String openCase(String type, String targetNo, String failCode) {
        Optional<String> existing = jdbcTemplate.query(
                "SELECT case_no FROM ops_case WHERE target_no = ? AND type = ? AND status <> 'CLOSED' LIMIT 1",
                (rs, rowNum) -> rs.getString("case_no"), targetNo, type).stream().findFirst();
        if (existing.isPresent()) {
            return existing.get();
        }
        String caseNo = "CASE" + System.currentTimeMillis()
                + String.format("%04d", ThreadLocalRandom.current().nextInt(10_000));
        Instant slaDeadline = Instant.now().plus(Duration.ofHours(slaHours));
        try {
            KeyHolder keyHolder = new GeneratedKeyHolder();
            jdbcTemplate.update(con -> {
                var ps = con.prepareStatement("""
                        INSERT INTO ops_case (case_no, type, target_no, status, sla_deadline, detail, created_at)
                        VALUES (?, ?, ?, 'OPEN', ?, CAST(? AS JSON), ?)
                        """, new String[]{"id"});
                ps.setString(1, caseNo);
                ps.setString(2, type);
                ps.setString(3, targetNo);
                ps.setTimestamp(4, Timestamp.from(slaDeadline));
                ps.setString(5, "{\"failCode\":" + (failCode == null ? "null" : "\"" + failCode + "\"") + "}");
                ps.setTimestamp(6, Timestamp.from(Instant.now()));
                return ps;
            }, keyHolder);
        } catch (DuplicateKeyException ex) {
            return jdbcTemplate.queryForObject(
                    "SELECT case_no FROM ops_case WHERE target_no = ? AND type = ? AND status <> 'CLOSED' LIMIT 1",
                    String.class, targetNo, type);
        }
        return caseNo;
    }
}
