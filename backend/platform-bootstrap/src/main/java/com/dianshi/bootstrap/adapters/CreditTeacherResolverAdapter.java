package com.dianshi.bootstrap.adapters;

import java.util.List;

import com.dianshi.reputation.credit.CreditTeacherResolver;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/**
 * 适配 reputation 快照任务的活跃教师清单（T070）。
 */
@Component
public class CreditTeacherResolverAdapter implements CreditTeacherResolver {

    private final JdbcTemplate jdbcTemplate;

    public CreditTeacherResolverAdapter(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    @Override
    public List<Long> resolveActiveTeacherIds() {
        return jdbcTemplate.queryForList(
                "SELECT id FROM teacher WHERE status = 'ACTIVE' ORDER BY id", Long.class);
    }
}
