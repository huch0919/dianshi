package com.dianshi.common.idempotency;

import java.util.Optional;

/**
 * 幂等记录的持久化端口。数据库以 uk_idem 唯一约束兜底并发。
 */
public interface IdempotencyRepository {

    Optional<IdempotencyRecord> find(String idemKey);

    /**
     * @return true 表示插入成功；false 表示唯一键冲突（已有记录）
     */
    boolean insert(IdempotencyRecord record);

    /**
     * 仅当 result_ref 仍为空时写入，保证并发下只有首个完成者生效。
     */
    int markSucceeded(String idemKey, String resultRef);

    /**
     * 仅删除未完成的记录（失败重试语义），不会影响已成功记录。
     */
    int deleteUnfinished(String idemKey);
}
