package smartsuite.app.bp.pur.transfer;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestTemplate;

/**
 * Agent -> EMS (1~5번 IF), Agent -> ERP (6번 IF) 호출 클라이언트.
 * 요청/응답은 모두 Map<String, Object> 로 주고받는다.
 */
@Component
public class TransferIfClient {

    private static final Logger LOG = LoggerFactory.getLogger(TransferIfClient.class);

    @Value("${transfer.if.ems.base-url}")
    private String emsBaseUrl;

    @Value("${transfer.if.erp.base-url}")
    private String erpBaseUrl;

    @Value("${transfer.if.ems.path.request-list:/if/transfer/request-list}")
    private String pathRequestList;      // 1. 재고 이체 청구목록 조회

    @Value("${transfer.if.ems.path.approve:/if/transfer/approve}")
    private String pathApprove;          // 2. To Bin 변경 및 이체승인

    @Value("${transfer.if.ems.path.reject:/if/transfer/reject}")
    private String pathReject;           // 3. 이체 반려 요청

    @Value("${transfer.if.ems.path.restore-bin:/if/transfer/restore-bin}")
    private String pathRestoreBin;       // 4. To Bin 원복 요청

    @Value("${transfer.if.ems.path.follow-up:/if/transfer/follow-up}")
    private String pathFollowUp;         // 5. 후속처리 (반품, 택배 0건) 조회

    @Value("${transfer.if.erp.path.transfer:/if/erp/transfer}")
    private String pathErpTransfer;      // 6. 이체요청 정보 ERP 전달

    private final RestTemplate restTemplate;

    public TransferIfClient() {
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(5_000);
        factory.setReadTimeout(30_000);
        this.restTemplate = new RestTemplate(factory);
    }

    /* =========================================================
     * 1. 재고 이체 청구목록 조회 (request 없음)
     * ========================================================= */
    public List<Map<String, Object>> getTransferRequestList() {
        Object body = call(emsBaseUrl + pathRequestList, HttpMethod.GET, null);
        return toList(body);
    }

    /* =========================================================
     * 2. 청구목록 내 To Bin 변경 및 이체승인
     * ========================================================= */
    public Map<String, Object> approveTransfer(String partreqOid, Object toBin, Number transQty) {
        Map<String, Object> req = new HashMap<String, Object>();
        req.put(TransferConst.PARTREQ_OID, partreqOid);
        req.put(TransferConst.TO_BIN, toBin);
        req.put(TransferConst.TRANSFER_QTY, transQty);
        return toMap(call(emsBaseUrl + pathApprove, HttpMethod.POST, req));
    }

    /* =========================================================
     * 3. 이체 반려 요청
     * ========================================================= */
    public Map<String, Object> rejectTransfer(String partreqOid, String rejectReason) {
        Map<String, Object> req = new HashMap<String, Object>();
        req.put(TransferConst.PARTREQ_OID, partreqOid);
        req.put(TransferConst.REJECT_REASON, rejectReason);
        return toMap(call(emsBaseUrl + pathReject, HttpMethod.POST, req));
    }

    /* =========================================================
     * 4. To Bin 원복 요청
     * ========================================================= */
    public Map<String, Object> restoreToBin(String partreqOid) {
        Map<String, Object> req = new HashMap<String, Object>();
        req.put(TransferConst.PARTREQ_OID, partreqOid);
        return toMap(call(emsBaseUrl + pathRestoreBin, HttpMethod.POST, req));
    }

    /* =========================================================
     * 5. 후속처리 : 반품, 택배 0건 대상 조회
     * ========================================================= */
    public List<Map<String, Object>> getFollowUpTargets(Map<String, Object> param) {
        Object body = call(emsBaseUrl + pathFollowUp, HttpMethod.POST,
                param == null ? new HashMap<String, Object>() : param);
        return toList(body);
    }

    /* =========================================================
     * 6. 이체요청 정보 ERP 전달 (Agent -> ERP)
     * ========================================================= */
    public Map<String, Object> sendTransferToErp(Map<String, Object> transferInfo) {
        return toMap(call(erpBaseUrl + pathErpTransfer, HttpMethod.POST, transferInfo));
    }

    /* ---------------------------------------------------------
     * 공통
     * --------------------------------------------------------- */
    private Object call(String url, HttpMethod method, Map<String, Object> body) {
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        headers.setAccept(Collections.singletonList(MediaType.APPLICATION_JSON));

        HttpEntity<Map<String, Object>> entity = new HttpEntity<Map<String, Object>>(body, headers);

        LOG.info("[TRANSFER-IF] {} {} request={}", method, url, body);
        ResponseEntity<Object> res = restTemplate.exchange(url, method, entity, Object.class);
        LOG.info("[TRANSFER-IF] {} {} status={}", method, url, res.getStatusCode());
        return res.getBody();
    }

    /** 응답이 배열이거나 {"list":[...]} / {"data":[...]} 형태 모두 허용 */
    @SuppressWarnings("unchecked")
    private List<Map<String, Object>> toList(Object body) {
        if (body == null) {
            return new ArrayList<Map<String, Object>>();
        }
        if (body instanceof List) {
            return (List<Map<String, Object>>) body;
        }
        if (body instanceof Map) {
            Map<String, Object> map = (Map<String, Object>) body;
            for (String key : new String[] {"list", "data", "result"}) {
                if (map.get(key) instanceof List) {
                    return (List<Map<String, Object>>) map.get(key);
                }
            }
        }
        return new ArrayList<Map<String, Object>>();
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> toMap(Object body) {
        if (body instanceof Map) {
            return (Map<String, Object>) body;
        }
        return new HashMap<String, Object>();
    }
}
