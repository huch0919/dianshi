package com.dianshi.catalog.verify;

import java.time.LocalDate;
import java.util.List;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import com.dianshi.catalog.domain.Teacher;
import com.dianshi.catalog.domain.TeacherRepository;
import com.dianshi.catalog.search.TeacherIndexPort;

/**
 * 资质到期扫描：cert_expire_at 早于今天的 APPROVED 教师推进为 EXPIRED，并从 ES 索引摘除。
 * 周期扫描由 {@code dianshi.verify.expiry-scan-enabled} 控制（默认开启，默认间隔 60s，
 * 契约要求 EXPIRED 后 1 分钟内从检索结果消失）；运维仍可手动调用 {@code expireOverdue(LocalDate)}。
 */
@Component
public class VerifyExpiryJob {

    private static final Logger log = LoggerFactory.getLogger(VerifyExpiryJob.class);

    private final TeacherRepository teacherRepository;
    private final TeacherIndexPort teacherIndexPort;
    private final boolean scanEnabled;

    public VerifyExpiryJob(TeacherRepository teacherRepository,
                           TeacherIndexPort teacherIndexPort,
                           @Value("${dianshi.verify.expiry-scan-enabled:true}") boolean scanEnabled) {
        this.teacherRepository = teacherRepository;
        this.teacherIndexPort = teacherIndexPort;
        this.scanEnabled = scanEnabled;
    }

    @Scheduled(fixedDelayString = "${dianshi.verify.expiry-scan-interval-ms:60000}")
    public void scheduledScan() {
        if (!scanEnabled) {
            return;
        }
        int expired = expireOverdue(LocalDate.now());
        if (expired > 0) {
            log.info("资质到期扫描完成，本次过期教师数={}", expired);
        }
    }

    /** 返回本次扫描发现的过期教师数量。 */
    public int expireOverdue(LocalDate today) {
        List<Teacher> expired = teacherRepository.listExpiredBefore(today);
        for (Teacher teacher : expired) {
            int rows = teacherRepository.updateVerifyStatus(teacher.teacherNo(),
                    Teacher.VerifyStatus.APPROVED, Teacher.VerifyStatus.EXPIRED,
                    teacher.verifyAt(), teacher.certExpireAt());
            if (rows == 0) {
                log.warn("教师资质状态已被并发推进，跳过摘除 teacherNo={}", teacher.teacherNo());
                continue;
            }
            teacherIndexPort.removeTeacher(teacher.teacherNo());
        }
        return expired.size();
    }
}
