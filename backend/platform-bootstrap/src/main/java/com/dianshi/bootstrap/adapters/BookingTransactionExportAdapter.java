package com.dianshi.bootstrap.adapters;

import com.dianshi.booking.export.TransactionExportController;
import com.dianshi.common.export.ExportSlice;
import com.dianshi.ops.export.DomainExportPort;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * 适配 ops 导出端口的 booking 成交与履约切片（T090/T091）。
 */
@Component("transactionExportPort")
public class BookingTransactionExportAdapter implements DomainExportPort {

    private final TransactionExportController controller;
    private final String internalToken;

    public BookingTransactionExportAdapter(
            TransactionExportController controller,
            @Value("${dianshi.export.internal-token:internal-dev-token}") String internalToken) {
        this.controller = controller;
        this.internalToken = internalToken;
    }

    @Override
    public ExportSlice export(String subjectNo, String subjectType) {
        return controller.exportTransactions(subjectNo, subjectType, internalToken);
    }
}
