package com.dianshi.matching.web;

import java.util.List;

import com.dianshi.common.error.ApiResult;
import com.dianshi.common.error.BusinessException;
import com.dianshi.common.error.ErrorCode;
import com.dianshi.matching.reason.MatchReason;
import com.dianshi.matching.result.MatchResultRecord;
import com.dianshi.matching.result.MatchResultRepository;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 追问「为什么推荐他」接口（/v1/matches/** 由 AuthInterceptor 强制 GUARDIAN 角色）。
 * Explanation 与首次展示同一快照原样读回（match_result 行只读，六项理由齐全）。
 */
@RestController
@RequestMapping("/v1/matches")
public class ExplainController {

    private final MatchResultRepository matchResultRepository;

    public ExplainController(MatchResultRepository matchResultRepository) {
        this.matchResultRepository = matchResultRepository;
    }

    /** 契约 Explanation（required: teacherNo/totalScore/reasons，coldStart 可空）。 */
    public record Explanation(String teacherNo, int totalScore, Boolean coldStart, List<MatchReason> reasons) {
    }

    @PostMapping("/{matchNo}/teachers/{teacherNo}/explain")
    public ApiResult<Explanation> explain(@PathVariable String matchNo, @PathVariable String teacherNo) {
        MatchResultRecord record = matchResultRepository.findMatchTeacher(matchNo, teacherNo)
                .orElseThrow(() -> new BusinessException(ErrorCode.NOT_FOUND,
                        "匹配结果不存在：" + matchNo + "/" + teacherNo));
        return ApiResult.ok(new Explanation(teacherNo, record.totalScore(), record.coldStart(), record.reasons()));
    }
}
