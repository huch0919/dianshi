package com.dianshi.catalog.profile;

import java.time.LocalDate;
import java.util.List;

import com.dianshi.catalog.domain.Teacher;
import com.dianshi.catalog.domain.TeacherRepository;
import com.dianshi.common.error.BusinessException;
import com.dianshi.common.error.ErrorCode;
import org.springframework.stereotype.Service;

/**
 * 教师档案编辑：仅 APPROVED 且资质未过期的教师可修改对外可见信息（否则 CONFLICT）。
 * <p>
 * 改价约定：price_per_lesson 在本服务即时更新，但<b>仅对新订单生效</b>——
 * 历史订单在 M3 下单时落库价格快照，改价不追溯。
 */
@Service
public class ProfileUpdateService {

    private final TeacherRepository teacherRepository;

    public ProfileUpdateService(TeacherRepository teacherRepository) {
        this.teacherRepository = teacherRepository;
    }

    public TeacherProfileView update(long accountId, ProfileUpdateCommand cmd) {
        Teacher teacher = requireTeacher(accountId);
        LocalDate today = LocalDate.now();
        if (teacher.verifyStatus() != Teacher.VerifyStatus.APPROVED) {
            throw new BusinessException(ErrorCode.CONFLICT, "审核未通过或资质已过期，禁止修改对外可见信息");
        }
        if (teacher.certExpireAt() != null && teacher.certExpireAt().isBefore(today)) {
            throw new BusinessException(ErrorCode.CONFLICT, "审核未通过或资质已过期，禁止修改对外可见信息");
        }
        validate(cmd);

        int rows = teacherRepository.updateProfile(teacher.teacherNo(),
                cmd.styleTags() == null ? List.of() : cmd.styleTags(),
                cmd.availability() == null ? List.of() : cmd.availability(),
                cmd.unitPrice(),
                cmd.onlineEnabled() != null && cmd.onlineEnabled(),
                cmd.radiusM(),
                teacher.baseLat(),
                teacher.baseLon(),
                teacher.version());
        if (rows == 0) {
            throw new BusinessException(ErrorCode.CONFLICT, "档案已被并发修改，请刷新后重试");
        }
        return toView(teacherRepository.findByTeacherNo(teacher.teacherNo()).orElse(teacher));
    }

    public TeacherProfileView get(long accountId) {
        return toView(requireTeacher(accountId));
    }

    private void validate(ProfileUpdateCommand cmd) {
        if (cmd == null) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "编辑指令不能为空");
        }
        if (cmd.unitPrice() == null || cmd.unitPrice() < 0) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "unitPrice 必须为非负的课酬单价（分）");
        }
        if (cmd.radiusM() != null && cmd.radiusM() < 0) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "radiusM 不能为负数");
        }
    }

    private Teacher requireTeacher(long accountId) {
        return teacherRepository.findByAccountId(accountId)
                .orElseThrow(() -> new BusinessException(ErrorCode.NOT_FOUND, "教师档案不存在: " + accountId));
    }

    private static TeacherProfileView toView(Teacher teacher) {
        return new TeacherProfileView(
                teacher.teacherNo(),
                teacher.displayName(),
                teacher.verifyStatus() == null ? null : teacher.verifyStatus().name(),
                teacher.certExpireAt(),
                teacher.styleTags(),
                teacher.teachYears(),
                teacher.pricePerLesson(),
                teacher.onlineEnabled(),
                teacher.radiusM(),
                teacher.creditScore(),
                teacher.feeTier(),
                0L,
                teacher.status());
    }
}
