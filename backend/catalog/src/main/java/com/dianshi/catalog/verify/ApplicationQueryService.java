package com.dianshi.catalog.verify;

import java.util.List;

import com.dianshi.catalog.domain.ApplicationRecord;
import com.dianshi.catalog.domain.Teacher;
import com.dianshi.catalog.domain.TeacherRepository;
import com.dianshi.common.error.BusinessException;
import com.dianshi.common.error.ErrorCode;
import org.springframework.stereotype.Service;

/**
 * 入驻申请查询：运营端按状态拉取待审清单；教师端仅能查看本人申请（归属校验 FORBIDDEN）。
 */
@Service
public class ApplicationQueryService {

    private final TeacherRepository teacherRepository;

    public ApplicationQueryService(TeacherRepository teacherRepository) {
        this.teacherRepository = teacherRepository;
    }

    public List<ApplicationView> listByStatus(String status) {
        if (status == null || status.isBlank()) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "status 不能为空");
        }
        String normalized = status.trim().toUpperCase();
        try {
            Teacher.VerifyStatus.valueOf(normalized);
        } catch (IllegalArgumentException e) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "未知审核状态: " + status);
        }
        return teacherRepository.selectApplicationsByStatus(normalized).stream()
                .map(ApplicationView::from)
                .toList();
    }

    /** 教师端查询本人申请：归属不匹配抛 FORBIDDEN，不泄露申请存在性以外的信息。 */
    public ApplicationView getOwn(String applicationNo, long accountId) {
        ApplicationRecord application = teacherRepository.findApplicationByNo(applicationNo)
                .orElseThrow(() -> new BusinessException(ErrorCode.NOT_FOUND, "入驻申请不存在: " + applicationNo));
        if (application.accountId() != accountId) {
            throw new BusinessException(ErrorCode.FORBIDDEN, "只能查看本人的入驻申请");
        }
        return ApplicationView.from(application);
    }
}
