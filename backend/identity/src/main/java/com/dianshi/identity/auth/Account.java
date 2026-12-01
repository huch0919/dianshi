package com.dianshi.identity.auth;

import java.time.Instant;

/**
 * account 表实体。
 */
public record Account(
        Long id,
        String accountNo,
        String username,
        String passwordHash,
        Role role,
        String status,
        Instant createdAt,
        Instant updatedAt,
        long version) {
}
