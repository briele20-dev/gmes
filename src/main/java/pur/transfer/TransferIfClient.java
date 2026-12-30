package pur.transfer;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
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
 * Agent -> EMS (1~6번 IF), Agent -> ERP (7번 IF) 호출 클라이언트.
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

    // [TEMP] 1번 IF 요청 필드 siteid (EMS 연동 확정 후 삭제). 요청 본문이 생겨 기본 메서드를 POST 로 한다.
    @Value("${transfer.temp.request-siteid:PU10, PU40, P1C4, P1C5, PU30}")
    private String tempRequestSiteid;

    @Value("${transfer.temp.request-list-method:POST}")
    private String tempRequestListMethod;

    // 2번(이체승인), 3번(이체반려) IF 요청의 userid
    @Value("${transfer.if.ems.userid:Nanoaxis}")
    private String emsUserid;

    @Value("${transfer.if.ems.path.approve:/if/transfer/approve}")
    private String pathApprove;          // 2. To Bin 변경 및 이체승인

    @Value("${transfer.if.ems.path.reject:/if/transfer/reject}")
    private String pathReject;           // 3. 이체 반려 요청

    @Value("${transfer.if.ems.path.restore-bin:/if/transfer/restore-bin}")
    private String pathRestoreBin;       // 4. To Bin 원복 요청

    @Value("${transfer.if.ems.path.follow-up:/if/transfer/follow-up}")
    private String pathFollowUp;         // 5. 후속처리 (반품, 택배 0건) 조회

    // @Value("${transfer.if.ems.path.agent-status:/if/transfer/agent-status}")
    // private String pathAgentStatus;      // 6. Agent 처리상태 입력 요청

    @Value("${transfer.if.erp.path.transfer:/if/erp/transfer}")
    private String pathErpTransfer;      // 7. 이체요청 정보 ERP 전달

    private final RestTemplate restTemplate;

    public TransferIfClient() {
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(5_000);
        factory.setReadTimeout(30_000);
        this.restTemplate = new RestTemplate(factory);
    }

    /* =========================================================
     * 1. 재고 이체 청구목록 조회
     *    요청 : {"siteid": "PU10, PU40, P1C4, P1C5, PU30"}  [TEMP] 임시 요청 필드 (추후 삭제)
     * ========================================================= */
    public List<Map<String, Object>> getTransferRequestList() {
        // [TEMP] siteid 임시 요청 필드 (추후 삭제 : 아래 4줄과 위의 tempRequest* 필드, transfer.temp.* 설정)
        Map<String, Object> req = new HashMap<String, Object>();
        req.put("siteid", tempRequestSiteid);
        HttpMethod method = "GET".equalsIgnoreCase(tempRequestListMethod) ? HttpMethod.GET : HttpMethod.POST;
        Object body = call(emsBaseUrl + pathRequestList, method, req);
        return toList(body);
    }

    /* =========================================================
     * 2. 청구목록 내 To Bin 변경 및 이체승인
     * ========================================================= */
    /**
     * 요청 : TransferConst.BIN_REQUEST_FIELDS (To Bin 은 세 번째 자리를 8 로 바꾼 값)
     *       + siteid (= REQUEST_SITEID, From 사업장), userid (= "Nanoaxis")
     * 응답 : 처리 성공 여부(RESULT_CD), 오류 메시지(RESULT_MSG)
     */
    public Map<String, Object> approveTransfer(Map<String, Object> req, String requestSiteid) {
        Map<String, Object> body = new LinkedHashMap<String, Object>(req);
        body.put("siteid", requestSiteid);
        body.put("userid", emsUserid);
        return toMap(call(emsBaseUrl + pathApprove, HttpMethod.POST, body));
    }

    /* =========================================================
     * 3. 이체 반려 요청 : 반려사유를 EMS 반려사유 필드(TRANS_REJT_REASON)에 담아 보낸다
     * ========================================================= */
    public Map<String, Object> rejectTransfer(String partreqOid, String requestSiteid, String rejectReason) {
        Map<String, Object> req = new LinkedHashMap<String, Object>();
        req.put(TransferConst.PARTREQ_OID, partreqOid);
        req.put(TransferConst.TRANS_REJT_REASON, rejectReason);
        req.put("siteid", requestSiteid);      // = REQUEST_SITEID (From 사업장)
        req.put("userid", emsUserid);
        return toMap(call(emsBaseUrl + pathReject, HttpMethod.POST, req));
    }

    /* =========================================================
     * 4. To Bin 원복 요청 (ERP 역이체 성공 후)
     *    요청 : TransferConst.BIN_REQUEST_FIELDS (TO_BIN = 변경한 To Bin, TRANS_QTY = 역이체 수량)
     *    응답 : 처리 성공 여부(RESULT_CD), 오류 메시지(RESULT_MSG)
     * ========================================================= */
    public Map<String, Object> restoreToBin(Map<String, Object> req) {
        return toMap(call(emsBaseUrl + pathRestoreBin, HttpMethod.POST, req));
    }

    /* =========================================================
     * 5. 후속처리 : 반품, 택배 0건 대상 조회 (request 없음)
     * ========================================================= */
    public List<Map<String, Object>> getFollowUpTargets() {
        Object body = call(emsBaseUrl + pathFollowUp, HttpMethod.GET, null);
        return toList(body);
    }

    // [IF-06 Agent 처리상태 입력 요청 - 사용안함] 주석 처리 (호출부: TransferStepSupport.notifyAgentStatus 도 주석 처리)
    // /* =========================================================
     // * 6. Agent 처리상태 입력 요청 (Agent -> EMS)
     // *    요청 : PARTREQ_OID(내부 식별키), AGENT_STATUS(P 처리중 / Y 처리완료 / F 처리실패)
     // *    응답 : 처리 성공 여부(RESULT_CD), 오류 메시지(RESULT_MSG)
     // * ========================================================= */
    // public Map<String, Object> sendAgentStatus(String partreqOid, String agentStatus) {
        // Map<String, Object> req = new HashMap<String, Object>();
        // req.put(TransferConst.PARTREQ_OID, partreqOid);
        // req.put(TransferConst.AGENT_STATUS, agentStatus);
        // return toMap(call(emsBaseUrl + pathAgentStatus, HttpMethod.POST, req));
    // }

    /* =========================================================
     * 7. 이체요청 정보 ERP 전달 (Agent -> ERP)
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
