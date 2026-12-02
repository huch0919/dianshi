package com.dianshi.booking.review;

import java.security.SecureRandom;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Map;
import java.util.Set;

import com.dianshi.booking.domain.TrialLesson;
import com.dianshi.booking.domain.TrialLessonRepository;
import com.dianshi.booking.statemachine.TrialStates;
import com.dianshi.booking.web.ReviewCommand;
import com.dianshi.common.audit.AuditContext;
import com.dianshi.common.error.BusinessException;
import com.dianshi.common.error.ErrorCode;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;

/**
 * 试课三方评价（T050）：家长/学生/教师各一条（uk_trial_reviewer 承载），任一缺失不影响
 * 其他方可见。
 * <ul>
 *   <li>仅 COMPLETED 的试课可评价（否则 CONFLICT「试课结束后才可评价」）；</li>
 *   <li>reviewer_account_id 取 AuditContext 当前账号；</li>
 *   <li>四维评分 clarity/patience/effectiveness/punctuality 各 1..5（缺失或越界 400）；</li>
 *   <li>proxy_flag：学生 &lt;12 岁由家长代评需置 true。</li>
 * </ul>
 */
@Service
public class TrialReviewService {

    private static final DateTimeFormatter STAMP =
            DateTimeFormatter.ofPattern("yyyyMMddHHmmss").withZone(ZoneOffset.UTC);
    private static final SecureRandom RANDOM = new SecureRandom();
    private static final Set<String> REVIEWER_ROLES = Set.of("GUARDIAN", "STUDENT", "TEACHER");
    private static final List<String> SCORE_DIMENSIONS =
            List.of("clarity", "patience", "effectiveness", "punctuality");

    private final TrialLessonRepository trialLessonRepository;
    private final TrialReviewRepository trialReviewRepository;

    public TrialReviewService(TrialLessonRepository trialLessonRepository,
                              TrialReviewRepository trialReviewRepository) {
        this.trialLessonRepository = trialLessonRepository;
        this.trialReviewRepository = trialReviewRepository;
    }

    /** 提交评价（契约 POST /v1/trials/{trialNo}/reviews，201）。 */
    public TrialReviewView submitReview(String trialNo, ReviewCommand cmd) {
        TrialLesson trial = trialLessonRepository.findByTrialNo(trialNo)
                .orElseThrow(() -> new BusinessException(ErrorCode.NOT_FOUND, "试课不存在：" + trialNo));
        if (trial.status() != TrialStates.COMPLETED) {
            throw new BusinessException(ErrorCode.CONFLICT, "试课结束后才可评价，当前：" + trial.status());
        }
        if (cmd.reviewerRole() == null || !REVIEWER_ROLES.contains(cmd.reviewerRole())) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "评价方不合法：" + cmd.reviewerRole());
        }
        validateScores(cmd.scores());
        Long reviewerAccountId = AuditContext.actorAccountId();
        if (reviewerAccountId == null) {
            throw new BusinessException(ErrorCode.UNAUTHORIZED, "未认证或登录已过期");
        }
        TrialReview review = new TrialReview(null, nextReviewNo(), trialNo, cmd.reviewerRole(),
                reviewerAccountId, cmd.scores(), cmd.content(), Boolean.TRUE.equals(cmd.proxyByGuardian()), null);
        try {
            trialReviewRepository.insert(review);
        } catch (DuplicateKeyException e) {
            throw new BusinessException(ErrorCode.CONFLICT, "该角色已评价");
        }
        return viewOf(review);
    }

    /** 试课的全部评价（契约 GET 实现超集）：三方各自记录，任一缺失不影响其他方可见。 */
    public List<TrialReviewView> listByTrial(String trialNo) {
        return trialReviewRepository.findByTrialNo(trialNo).stream()
                .map(TrialReviewService::viewOf)
                .toList();
    }

    // ---------------------------------------------------------------- helpers

    private void validateScores(Map<String, Integer> scores) {
        if (scores == null) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "缺少四维评分");
        }
        for (String dimension : SCORE_DIMENSIONS) {
            Integer value = scores.get(dimension);
            if (value == null || value < 1 || value > 5) {
                throw new BusinessException(ErrorCode.BAD_REQUEST, "评分 " + dimension + " 须在 1..5");
            }
        }
    }

    private static TrialReviewView viewOf(TrialReview review) {
        return new TrialReviewView(review.reviewNo(), review.trialNo(), review.reviewerRole(),
                review.scores(), review.content(), review.proxyFlag(), review.createdAt());
    }

    /** reviewNo = "RV" + UTC 时间戳 + 6 位随机段。 */
    private static String nextReviewNo() {
        return "RV" + STAMP.format(Instant.now()) + String.format("%06d", RANDOM.nextInt(1_000_000));
    }
}
