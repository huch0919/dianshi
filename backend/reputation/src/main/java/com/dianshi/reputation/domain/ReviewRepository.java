package com.dianshi.reputation.domain;

import java.util.List;
import java.util.Optional;

/**
 * 评价仓储接口（T068，契约 review 表 + uk_order_reviewer 一单一评）。
 * <p>
 * 幂等与唯一约束由仓储实现兜底：{@code existsByLessonAndReviewer} 命中即拒绝二次提交；
 * {@code save} 直插，冲突抛 {@link org.springframework.dao.DuplicateKeyException}。
 */
public interface ReviewRepository {

    /** 落库（直插，uk_order_reviewer 冲突抛 DuplicateKeyException）。 */
    Review save(Review review);

    /** 一单一评预检（存在即 409）。 */
    boolean existsByLessonAndReviewer(String lessonNo, Review.ReviewerRole role, long accountId);

    /** 按业务编号查询。 */
    Optional<Review> findByReviewNo(String reviewNo);

    /** 按教师聚合（索引 idx_teacher_created）。 */
    List<Review> findByTeacherId(long teacherId);

    /** 按状态聚合（HIDDEN 不计入积分，T065 验收）。 */
    List<Review> findByStatus(Review.ReviewStatus status);
}
