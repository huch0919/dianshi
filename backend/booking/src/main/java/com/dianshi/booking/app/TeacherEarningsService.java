package com.dianshi.booking.app;

import java.time.Instant;
import java.util.List;

import com.dianshi.booking.domain.Order;
import com.dianshi.booking.domain.OrderRepository;
import com.dianshi.catalog.domain.TeacherRepository;
import com.dianshi.common.error.BusinessException;
import com.dianshi.common.error.ErrorCode;
import com.dianshi.settlement.port.SettlementPort;
import org.springframework.stereotype.Service;

/**
 * 教师收入明细（T063 booking 半，契约 GET /v1/teacher/earnings）。
 * settlement 不读业务库：booking 先按 teacher 定位其名下订单号集合，再经 settlement 端口
 * 取资金行，按 settledAt 过滤期内数据并汇总期内到手合计。
 */
@Service
public class TeacherEarningsService {

    private final TeacherRepository teacherRepository;
    private final OrderRepository orderRepository;
    private final SettlementPort settlementPort;

    public TeacherEarningsService(TeacherRepository teacherRepository,
                                  OrderRepository orderRepository,
                                  SettlementPort settlementPort) {
        this.teacherRepository = teacherRepository;
        this.orderRepository = orderRepository;
        this.settlementPort = settlementPort;
    }

    /** 收入明细（from/to 为 UTC 半开区间 [from, to)，可空表示不限），返回期内收入行与合计。 */
    public EarningsPage earnings(long accountId, Instant from, Instant to) {
        long teacherId = teacherRepository.findIdByAccountId(accountId)
                .orElseThrow(() -> new BusinessException(ErrorCode.NOT_FOUND, "当前账号不是教师"));
        List<String> orderNos = orderRepository.listByTeacher(teacherId).stream()
                .map(Order::orderNo)
                .toList();
        if (orderNos.isEmpty()) {
            return new EarningsPage(List.of(), 0L);
        }
        List<EarningsPage.EarningsItem> items = settlementPort.listEarnings(orderNos).stream()
                .filter(line -> inPeriod(line.settledAt(), from, to))
                .map(line -> new EarningsPage.EarningsItem(line.ledgerNo(), line.lessonNo(),
                        line.grossAmount(), line.platformFee(), line.netAmount(), line.settledAt()))
                .toList();
        long periodNetTotal = items.stream().mapToLong(EarningsPage.EarningsItem::netAmount).sum();
        return new EarningsPage(items, periodNetTotal);
    }

    // ---------------------------------------------------------------- helpers

    /** settledAt ∈ [from, to)（半开区间，二者皆可空）；settlement 行缺 settledAt 视为期外。 */
    private static boolean inPeriod(Instant settledAt, Instant from, Instant to) {
        if (settledAt == null) {
            return false;
        }
        if (from != null && settledAt.isBefore(from)) {
            return false;
        }
        return to == null || settledAt.isBefore(to);
    }
}
