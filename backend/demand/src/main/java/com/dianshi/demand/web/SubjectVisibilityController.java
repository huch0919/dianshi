package com.dianshi.demand.web;

import java.util.List;

import com.dianshi.common.error.ApiResult;
import com.dianshi.demand.visibility.SubjectVisibilityService;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 家长端科目入口可见性（T074，R2 兜底开关的读取侧）。
 * 前端按 {@code hiddenSubjects} 过滤科目选项；开关由运营端写入，改配置无需发版。
 */
@RestController
@RequestMapping("/v1/parent/subject-visibility")
public class SubjectVisibilityController {

    private final SubjectVisibilityService subjectVisibilityService;

    public SubjectVisibilityController(SubjectVisibilityService subjectVisibilityService) {
        this.subjectVisibilityService = subjectVisibilityService;
    }

    @GetMapping
    public ApiResult<SubjectVisibilityView> view(@RequestParam(required = false) String gradeBand,
                                                 @RequestParam(required = false) String region) {
        return ApiResult.ok(new SubjectVisibilityView(
                List.copyOf(subjectVisibilityService.hiddenSubjects(gradeBand, region))));
    }

    /** 隐藏科目码列表；前端只做「不渲染」，服务端校验口径不变。 */
    public record SubjectVisibilityView(List<String> hiddenSubjects) {
    }
}
