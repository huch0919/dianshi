package com.dianshi.booking.export;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.dianshi.booking.domain.Lesson;
import com.dianshi.booking.domain.LessonRepository;
import com.dianshi.booking.domain.Order;
import com.dianshi.booking.domain.OrderRepository;
import com.dianshi.catalog.domain.TeacherRepository;
import com.dianshi.common.error.BusinessException;
import com.dianshi.common.error.ErrorCode;
import com.dianshi.common.export.ExportSlice;
import com.dianshi.common.export.InternalTokenGuard;
import com.dianshi.common.export.SubjectType;
import com.dianshi.demand.student.StudentProfile;
import com.dianshi.demand.student.StudentProfileRepository;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * booking 域只读导出端口（T104，internal-export-api.yaml）：订单、课次与消课记录。
 * <ul>
 *   <li>资金流水不落本域导出：响应不含 unitPrice/totalAmount/platformFeeBps 等任何金额字段；</li>
 *   <li>按主体过滤：TEACHER 经 teacherNo 映射教师 id；STUDENT 经学号映射学生 id；
 *       GUARDIAN 以账号 id 过滤；</li>
 *   <li>{@code X-Internal-Token} 无效返回 401。</li>
 * </ul>
 */
@RestController
public class TransactionExportController {

    private static final String DOMAIN = "booking";

    private final OrderRepository orderRepository;
    private final LessonRepository lessonRepository;
    private final TeacherRepository teacherRepository;
    private final StudentProfileRepository studentRepository;
    private final String internalToken;

    public TransactionExportController(OrderRepository orderRepository,
                                       LessonRepository lessonRepository,
                                       TeacherRepository teacherRepository,
                                       StudentProfileRepository studentRepository,
                                       @Value("${dianshi.export.internal-token:internal-dev-token}") String internalToken) {
        this.orderRepository = orderRepository;
        this.lessonRepository = lessonRepository;
        this.teacherRepository = teacherRepository;
        this.studentRepository = studentRepository;
        this.internalToken = internalToken;
    }

    @GetMapping("/internal/export/booking/{subjectNo}/transactions")
    public ExportSlice exportTransactions(
            @PathVariable String subjectNo,
            @RequestParam String subjectType,
            @RequestHeader(value = "X-Internal-Token", required = false) String token) {
        InternalTokenGuard.assertValid(token, internalToken);
        SubjectType type = SubjectType.parse(subjectType);

        List<Map<String, Object>> rows = new ArrayList<>();
        for (Order order : resolveOrders(type, subjectNo)) {
            rows.add(orderRow(order));
            for (Lesson lesson : lessonRepository.listByOrderNo(order.orderNo())) {
                rows.add(lessonRow(lesson));
            }
        }
        return ExportSlice.of(DOMAIN, subjectNo, rows);
    }

    private List<Order> resolveOrders(SubjectType type, String subjectNo) {
        return switch (type) {
            case TEACHER -> orderRepository.listByTeacher(teacherIdOf(subjectNo));
            case STUDENT -> orderRepository.listByStudent(studentIdOf(subjectNo));
            case GUARDIAN -> orderRepository.listByGuardian(parseLong(subjectNo, "监护人账号 id"));
        };
    }

    private long teacherIdOf(String teacherNo) {
        return teacherRepository.findIdByTeacherNo(teacherNo)
                .orElseThrow(() -> new BusinessException(ErrorCode.NOT_FOUND, "教师不存在：" + teacherNo));
    }

    private long studentIdOf(String studentNo) {
        StudentProfile student = studentRepository.findByStudentNo(studentNo)
                .orElseThrow(() -> new BusinessException(ErrorCode.NOT_FOUND, "学生不存在：" + studentNo));
        return student.id();
    }

    private static long parseLong(String value, String label) {
        try {
            return Long.parseLong(value);
        } catch (NumberFormatException ex) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, label + " 必须为数字：" + value);
        }
    }

    /** 订单行：仅履约元数据，不含任何金额字段。 */
    private static Map<String, Object> orderRow(Order order) {
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("recordType", "ORDER");
        row.put("orderNo", order.orderNo());
        row.put("packageLessons", order.packageLessons());
        row.put("status", order.status().name());
        row.put("paidAt", order.paidAt());
        row.put("escrowTxnNo", order.escrowTxnNo());
        row.put("closedReason", order.closedReason());
        row.put("createdAt", order.createdAt());
        return row;
    }

    /** 课次行：含消课时间与爽约责任方，不含资金字段。 */
    private static Map<String, Object> lessonRow(Lesson lesson) {
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("recordType", "LESSON");
        row.put("lessonNo", lesson.lessonNo());
        row.put("orderNo", lesson.orderNo());
        row.put("seqNo", lesson.seqNo());
        row.put("scheduledStart", lesson.scheduledStart());
        row.put("scheduledEnd", lesson.scheduledEnd());
        row.put("mode", lesson.mode());
        row.put("teacherCheckinAt", lesson.teacherCheckinAt());
        row.put("confirmDeadline", lesson.confirmDeadline());
        row.put("confirmedAt", lesson.confirmedAt());
        row.put("status", lesson.status().name());
        row.put("noShowParty", lesson.noShowParty());
        row.put("noShowAt", lesson.noShowAt());
        row.put("refundRatioBps", lesson.refundRatioBps());
        row.put("createdAt", lesson.createdAt());
        return row;
    }
}
