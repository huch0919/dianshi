package com.dianshi.safety.insurance;

import java.util.Optional;

/**
 * 保单绑定仓储（T082）。
 */
public interface PolicyRepository {

    /** 落库（uk_policy_lesson 冲突抛 DuplicateKeyException）。 */
    Policy save(Policy policy);

    /** 按课次查询保单引用。 */
    Optional<Policy> findByLessonNo(String lessonNo);
}
