package com.dianshi.booking.domain;

import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

import com.dianshi.booking.statemachine.OrderStates;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.jdbc.support.KeyHolder;
import org.springframework.stereotype.Repository;

/**
 * {@code order} 表 JDBC 仓储（record + JdbcTemplate；表名为 MySQL 保留字，SQL 一律反引号引用）。
 * 状态推进带 from 条件乐观推进（并发已推进返回 0 行）；推进到 PAID 时补写 paid_at。
 */
@Repository
public class OrderRepository {

    private static final String INSERT_SQL = """
            INSERT INTO `order` (order_no, guardian_account_id, student_id, teacher_id, package_lessons,
                                 unit_price, total_amount, platform_fee_bps, fee_tier, status)
            VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
            """;
    private static final String SELECT_SQL = """
            SELECT id, order_no, guardian_account_id, student_id, teacher_id, package_lessons, unit_price,
                   total_amount, platform_fee_bps, fee_tier, status, paid_at, escrow_txn_no, closed_reason, created_at
            FROM `order`
            """;

    private static final RowMapper<Order> ROW_MAPPER = (rs, rowNum) -> new Order(
            rs.getLong("id"),
            rs.getString("order_no"),
            rs.getLong("guardian_account_id"),
            rs.getLong("student_id"),
            rs.getLong("teacher_id"),
            rs.getInt("package_lessons"),
            rs.getLong("unit_price"),
            rs.getLong("total_amount"),
            rs.getInt("platform_fee_bps"),
            rs.getString("fee_tier"),
            OrderStates.valueOf(rs.getString("status")),
            toInstant(rs.getTimestamp("paid_at")),
            rs.getString("escrow_txn_no"),
            rs.getString("closed_reason"),
            toInstant(rs.getTimestamp("created_at")));

    private final JdbcTemplate jdbcTemplate;

    public OrderRepository(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    /** 插入订单（status=CREATED，unit_price/fee_tier 为锁定快照）；uk_order_no 冲突抛 DuplicateKeyException。 */
    public void insert(Order order) {
        KeyHolder keyHolder = new GeneratedKeyHolder();
        jdbcTemplate.update(con -> {
            PreparedStatement ps = con.prepareStatement(INSERT_SQL, Statement.RETURN_GENERATED_KEYS);
            ps.setString(1, order.orderNo());
            ps.setLong(2, order.guardianAccountId());
            ps.setLong(3, order.studentId());
            ps.setLong(4, order.teacherId());
            ps.setInt(5, order.packageLessons());
            ps.setLong(6, order.unitPrice());
            ps.setLong(7, order.totalAmount());
            ps.setInt(8, order.platformFeeBps());
            ps.setString(9, order.feeTier());
            ps.setString(10, order.status().name());
            return ps;
        }, keyHolder);
        Number key = keyHolder.getKey();
        if (key == null) {
            throw new IllegalStateException("order 插入未返回自增主键");
        }
    }

    public Optional<Order> findByOrderNo(String orderNo) {
        List<Order> rows = jdbcTemplate.query(SELECT_SQL + " WHERE order_no = ?", ROW_MAPPER, orderNo);
        return rows.stream().findFirst();
    }

    /**
     * 按 from 条件乐观推进状态（并发已推进/终态返回 0），返回受影响行数；
     * 推进到 PAID 时补写 paid_at（幂等，不覆盖既有值）。
     */
    public int updateStatus(String orderNo, OrderStates from, OrderStates to) {
        return jdbcTemplate.update("""
                UPDATE `order`
                SET status = ?,
                    paid_at = CASE WHEN ? = 'PAID' AND paid_at IS NULL THEN NOW(3) ELSE paid_at END,
                    version = version + 1
                WHERE order_no = ? AND status = ?
                """, to.name(), to.name(), orderNo, from.name());
    }

    /** 回填托管流水号（重复事件重复回填同值，幂等）。 */
    public int updateEscrowTxnNo(String orderNo, String escrowTxnNo) {
        return jdbcTemplate.update(
                "UPDATE `order` SET escrow_txn_no = ?, version = version + 1 WHERE order_no = ?",
                escrowTxnNo, orderNo);
    }

    /** 追加查询（T063 教师收入：教师名下全部订单，资金行经 settlement 端口取得）。 */
    public List<Order> listByTeacher(long teacherId) {
        return jdbcTemplate.query(
                SELECT_SQL + " WHERE teacher_id = ? ORDER BY created_at DESC", ROW_MAPPER, teacherId);
    }

    /** 监护人账号名下订单（导出端口使用，T104）。 */
    public List<Order> listByGuardian(long guardianAccountId) {
        return jdbcTemplate.query(
                SELECT_SQL + " WHERE guardian_account_id = ? ORDER BY created_at DESC",
                ROW_MAPPER, guardianAccountId);
    }

    /** 学生名下订单（导出端口使用，T104）。 */
    public List<Order> listByStudent(long studentId) {
        return jdbcTemplate.query(
                SELECT_SQL + " WHERE student_id = ? ORDER BY created_at DESC", ROW_MAPPER, studentId);
    }

    // ---------------------------------------------------------------- helpers

    private static Timestamp toTimestamp(Instant instant) {
        return instant == null ? null : Timestamp.from(instant);
    }

    private static Instant toInstant(Timestamp timestamp) {
        return timestamp == null ? null : timestamp.toInstant();
    }
}
