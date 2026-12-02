package com.dianshi.settlement.escrow;

import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 托管方回调入口（T099，契约 internal-escrow-api.yaml，仅内网/mTLS 通道暴露）。
 * AuthInterceptor 只拦 /v1/**，本控制器 /internal/** 无 JWT，安全由 X-Escrow-Signature 验签承担；
 * mTLS 由网关层终结。
 * 结果登记语义：除验签 401 / 请求体 400 外恒返回 200 Ack，记账失败不向托管方报错。
 */
@RestController
@RequestMapping("/internal/escrow")
public class EscrowCallbackController {

    private final EscrowSignatureVerifier signatureVerifier;
    private final EscrowCallbackService callbackService;

    public EscrowCallbackController(EscrowSignatureVerifier signatureVerifier,
                                    EscrowCallbackService callbackService) {
        this.signatureVerifier = signatureVerifier;
        this.callbackService = callbackService;
    }

    /** 托管入账结果回调（家长支付 → 课时费进入托管账户）。 */
    @PostMapping("/deposit-callback")
    public EscrowCallbackAck deposit(
            @RequestHeader(value = "X-Escrow-Signature", required = false) String signature,
            @RequestBody String rawBody) {
        signatureVerifier.verify(signature, rawBody);
        return callbackService.handle("DEPOSIT", rawBody);
    }

    /** 退款结果回调（托管账户 → 家长）。 */
    @PostMapping("/refund-callback")
    public EscrowCallbackAck refund(
            @RequestHeader(value = "X-Escrow-Signature", required = false) String signature,
            @RequestBody String rawBody) {
        signatureVerifier.verify(signature, rawBody);
        return callbackService.handle("REFUND", rawBody);
    }

    /** 按托管流水号查证（重放与对账补数）；无此流水返回 404。 */
    @GetMapping("/transactions/{escrowTxnNo}")
    public ResponseEntity<EscrowTransaction> transaction(@PathVariable String escrowTxnNo) {
        return ResponseEntity.ok(callbackService.transaction(escrowTxnNo));
    }
}
