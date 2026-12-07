package com.dianshi.identity.export;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.dianshi.common.export.ExportSlice;
import com.dianshi.common.export.InternalTokenGuard;
import com.dianshi.common.export.SubjectType;
import com.dianshi.identity.pii.GuardianConsentRecord;
import com.dianshi.identity.pii.GuardianConsentRepository;
import com.dianshi.identity.pii.PiiPersonRecord;
import com.dianshi.identity.pii.PiiPersonRepository;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * identity 域只读导出端口（T101，internal-export-api.yaml）：
 * <ul>
 *   <li>仅返回 {@code subjectNo} 对应的授权记录，不跨主体；</li>
 *   <li>PII 只返回<b>元数据</b>（字段是否存在、密钥版本、未成年标记、解密校验结果），
 *       任何情况下不返回明文；解密失败时仍返回元数据并标记 {@code decryptStatus=FAILED}；</li>
 *   <li>{@code X-Internal-Token} 无效返回 401。</li>
 * </ul>
 * <p>学生主体按业务约定 {@code personRef = PS-{studentNo}}（与 demand 建档一致），
 * 其余主体 personRef 与 subjectNo 相同。</p>
 */
@RestController
public class ConsentExportController {

    private static final String DOMAIN = "identity";
    private static final TypeReference<Map<String, Object>> JSON_OBJECT = new TypeReference<>() {
    };

    private final GuardianConsentRepository consentRepository;
    private final PiiPersonRepository piiPersonRepository;
    private final ObjectMapper objectMapper;
    private final String internalToken;

    public ConsentExportController(GuardianConsentRepository consentRepository,
                                   PiiPersonRepository piiPersonRepository,
                                   ObjectMapper objectMapper,
                                   @Value("${dianshi.export.internal-token:internal-dev-token}") String internalToken) {
        this.consentRepository = consentRepository;
        this.piiPersonRepository = piiPersonRepository;
        this.objectMapper = objectMapper;
        this.internalToken = internalToken;
    }

    @GetMapping("/internal/export/identity/{subjectNo}/consents")
    public ExportSlice exportConsents(
            @PathVariable String subjectNo,
            @RequestParam String subjectType,
            @RequestHeader(value = "X-Internal-Token", required = false) String token) {
        InternalTokenGuard.assertValid(token, internalToken);
        SubjectType type = SubjectType.parse(subjectType);
        String personRef = personRefOf(type, subjectNo);

        List<Map<String, Object>> rows = new ArrayList<>();
        for (GuardianConsentRecord consent : consentRepository.findByPersonRef(personRef)) {
            rows.add(consentRow(consent));
        }
        piiPersonRepository.findByPersonRef(personRef).ifPresent(record -> rows.add(piiRow(record)));
        return ExportSlice.of(DOMAIN, subjectNo, rows);
    }

    private Map<String, Object> consentRow(GuardianConsentRecord consent) {
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("recordType", "CONSENT");
        row.put("consentRef", consent.consentRef());
        row.put("personRef", consent.personRef());
        row.put("scope", parseScope(consent.scopeJson()));
        row.put("status", consent.revokedAt() == null ? "GRANTED" : "REVOKED");
        row.put("grantedAt", consent.grantedAt());
        row.put("revokedAt", consent.revokedAt());
        row.put("channel", consent.channel());
        return row;
    }

    private Map<String, Object> piiRow(PiiPersonRecord record) {
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("recordType", "PII_METADATA");
        row.put("personRef", record.personRef());
        row.put("keyVersion", record.keyVersion());
        row.put("minorFlag", record.minorFlag());
        row.put("createdAt", record.createdAt());
        row.put("fields", piiFieldPresence(record));
        row.put("decryptStatus", decryptStatus(record));
        return row;
    }

    /** 字段存在性（仅布尔），不外泄密文或明文。 */
    private static Map<String, Object> piiFieldPresence(PiiPersonRecord record) {
        Map<String, Object> fields = new LinkedHashMap<>();
        fields.put("realName", record.realNameEnc() != null);
        fields.put("idCard", record.idCardEnc() != null);
        fields.put("phone", record.phoneEnc() != null);
        fields.put("address", record.addressEnc() != null);
        return fields;
    }

    /** 只校验密文可否解密（篡改检测），结果仅以 OK/FAILED 呈现。 */
    private String decryptStatus(PiiPersonRecord record) {
        try {
            piiPersonRepository.loadDecrypted(record.personRef());
            return "OK";
        } catch (RuntimeException ex) {
            return "FAILED";
        }
    }

    private Map<String, Object> parseScope(String scopeJson) {
        if (scopeJson == null || scopeJson.isBlank()) {
            return Map.of();
        }
        try {
            return objectMapper.readValue(scopeJson, JSON_OBJECT);
        } catch (JsonProcessingException ex) {
            return Map.of("raw", scopeJson);
        }
    }

    private static String personRefOf(SubjectType type, String subjectNo) {
        return type == SubjectType.STUDENT ? "PS-" + subjectNo : subjectNo;
    }
}
