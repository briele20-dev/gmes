package pur.transfer;

import java.math.BigDecimal;
import java.net.SocketTimeoutException;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClientResponseException;

import static pur.transfer.TransferConst.*;
import static pur.transfer.TransferUtils.*;

/**
 * 신규이체 / 후속처리가 같이 쓰는 단계 실행, 상태 이력, 반려, EMS Bin 요청 구성.
 *
 * 상태 이력(STOCK_PROCESS_FCT) 은 외부 IF 호출 전에 바로 커밋되어야 하므로
 * 이 클래스와 호출 측 모두 @Transactional 로 묶지 않는다.
 */
@Component
public class TransferStepSupport {

    private static final Logger LOG = LoggerFactory.getLogger(TransferStepSupport.class);

    @Autowired
    private TransferIfClient ifClient;

    @Autowired
    private TransferRepository repository;

    /**
     * IF 단계 최대 재시도 횟수 (최초 호출 제외). 재시도는 다음 배치 때 한다.
     * 최초 1회 + 재시도 2회 = 3회 실패하면 ERROR_CONFIRMED 로 종료한다.
     */
    @Value("${transfer.retry.max:2}")
    private int maxRetry;

    /** 외부 IF 호출 */
    public interface IfCall {
        Map<String, Object> call();
    }

    /* =====================================================================
     * 처리 컨텍스트 / 상태 이력
     * ===================================================================== */

    /** 처리 1건의 공통 키 (PROCESS_ID, PARTREQ_OID, PROCESS_TYPE_CD, FOLLOWUP_ID) */
    public Map<String, Object> newContext(String oid, String processId, String processTypeCd, String followupId) {
        Map<String, Object> ctx = new HashMap<String, Object>();
        ctx.put(PROCESS_ID, processId);
        ctx.put(PARTREQ_OID, oid);
        ctx.put(PROCESS_TYPE_CD, processTypeCd);
        ctx.put(FOLLOWUP_ID, followupId);
        return ctx;
    }

    public Long insertLog(Map<String, Object> ctx, String stepCd, String statusCd,
                          String resultCd, String resultMsg, String agentRejtReason) {
        return insertLog(ctx, stepCd, statusCd, resultCd, resultMsg, agentRejtReason, null);
    }

    /**
     * 상태 이력 등록.
     * agentRejtReason : REJECTED 이력의 반려사유 / agentErrCd : ERROR, UNKNOWN 이력의 Agent 오류 코드
     */
    public Long insertLog(Map<String, Object> ctx, String stepCd, String statusCd,
                          String resultCd, String resultMsg, String agentRejtReason, String agentErrCd) {
        Map<String, Object> log = new HashMap<String, Object>(ctx);
        log.put(STEP_CD, stepCd);
        log.put(STATUS_CD, statusCd);
        log.put(RESULT_CD, resultCd);
        log.put(RESULT_MSG, cut(resultMsg));
        log.put(AGENT_REJT_REASON, cut(errorReason(statusCd, agentRejtReason)));
        log.put(AGENT_ERR_CD, agentErrCd);
        Long logId = repository.insertProcessLog(log);
        // [IF-06 사용안함] notifyAgentStatus(ctx, stepCd, statusCd);
        return logId;
    }

    /**
     * 기술 오류 이력의 AGENT_REJT_REASON 문구.
     * 사유가 따로 넘어오면 그대로 쓰고, 없을 때 STATUS_CD 로 STOCK_MSG_MAP_MST(MSG_TYPE_CD = COMMON) 문구를 쓴다.
     *   ERROR, UNKNOWN(AGENT_ERR_CD 저장 건) : MSG_CD = ERROR
     *   ERROR_CONFIRMED (재시도 초과 최종 오류) : MSG_CD = ERROR_CONFIRMED
     * 그 외 상태는 넘어온 값을 그대로 쓴다 (REJECTED 의 반려사유 등).
     */
    private String errorReason(String statusCd, String agentRejtReason) {
        if (!isBlank(agentRejtReason)) {
            return agentRejtReason;
        }
        if (STATUS_ERROR.equals(statusCd) || STATUS_UNKNOWN.equals(statusCd)) {
            return errorMessage(MSG_CD_ERROR, DEFAULT_MSG_ERROR);
        }
        if (STATUS_ERROR_CONFIRMED.equals(statusCd)) {
            return errorMessage(MSG_CD_ERROR_CONFIRMED, DEFAULT_MSG_ERROR_CONFIRMED);
        }
        return agentRejtReason;
    }

    private String errorMessage(String msgCd, String defaultText) {
        try {
            String text = repository.selectMessage(MSG_TYPE_COMMON, msgCd);
            return isBlank(text) ? defaultText : text;
        } catch (RuntimeException e) {
            LOG.warn("[TRANSFER] 오류 문구 조회 실패 MSG_CD={}", msgCd, e);
            return defaultText;
        }
    }

    /** 기술 오류(ERROR) 이력 등록 : Agent 오류 코드 저장 */
    public Long insertErrorLog(Map<String, Object> ctx, String stepCd, String statusCd,
                               String agentErrCd, String resultMsg) {
        return insertLog(ctx, stepCd, statusCd, null, resultMsg, null, agentErrCd);
    }

    /** 기술 오류(ERROR) 이력 갱신 : Agent 오류 코드 저장 */
    public void updateErrorLog(Map<String, Object> ctx, Long logId, String agentErrCd, String resultMsg) {
        updateLog(ctx, logId, STATUS_ERROR, null, resultMsg, null, agentErrCd);
    }

    public void updateLog(Map<String, Object> ctx, Long logId, String statusCd, String resultCd,
                          String resultMsg, String agentRejtReason) {
        updateLog(ctx, logId, statusCd, resultCd, resultMsg, agentRejtReason, null);
    }

    public void updateLog(Map<String, Object> ctx, Long logId, String statusCd, String resultCd,
                          String resultMsg, String agentRejtReason, String agentErrCd) {
        Map<String, Object> log = new HashMap<String, Object>();
        log.put(LOG_ID, logId);
        log.put(STATUS_CD, statusCd);
        log.put(RESULT_CD, resultCd);
        log.put(RESULT_MSG, cut(resultMsg));
        log.put(AGENT_REJT_REASON, cut(errorReason(statusCd, agentRejtReason)));
        log.put(AGENT_ERR_CD, agentErrCd);
        repository.updateProcessLog(log);
        // // SUCCESS 는 STEP_CD 에 따라 결과가 달라 이력에서 STEP_CD 를 조회한다 (그 외 상태는 STEP_CD 무관)
        // String stepCd = STATUS_SUCCESS.equals(statusCd) ? repository.selectProcessLogStep(logId) : null;
        // notifyAgentStatus(ctx, stepCd, statusCd);
    }

    // [IF-06 Agent 처리상태 입력 요청 - 사용안함] 아래 처리상태 판단(agentStatusOf)과 호출(notifyAgentStatus)은 주석 처리했다.
    // 다시 쓰려면 주석을 풀고 insertLog / updateLog 의 notifyAgentStatus 호출, TransferIfClient.sendAgentStatus 도 함께 푼다.
    // /* =====================================================================
     // * IF-06 Agent 처리상태 입력 요청
     // * ===================================================================== */

    // /**
     // * 처리유형, STEP_CD, STATUS_CD 로 처리상태를 판단한다. 해당하지 않으면 null.
     // * <pre>
     // *   (공통) INTAKE / IN_PROGRESS      : P 처리중
     // *   (공통) 무관 / ERROR_CONFIRMED    : F 처리실패
     // *   신규   GEMS_APPROVAL / SUCCESS   : Y 처리완료
     // *   신규   GEMS_REJECT   / SUCCESS   : F 처리실패
     // *   후속   GEMS_RESTORE  / SUCCESS   : Y 처리완료
     // *   후속   무관 / REJECTED           : F 처리실패
     // * </pre>
     // * stepCd 는 INTAKE / SUCCESS 판단에만 쓴다 (null 가능).
     // */
    // public static String agentStatusOf(Map<String, Object> ctx, String stepCd, String statusCd) {
        // boolean isNew = PROCESS_TYPE_NEW_TRANSFER.equals(ctx.get(PROCESS_TYPE_CD));
        // if (STATUS_ERROR_CONFIRMED.equals(statusCd)) {
            // return AGENT_STATUS_FAILED;
        // }
        // if (STATUS_IN_PROGRESS.equals(statusCd)) {
            // return STEP_INTAKE.equals(stepCd) ? AGENT_STATUS_PROCESSING : null;
        // }
        // if (STATUS_REJECTED.equals(statusCd)) {
            // return isNew ? null : AGENT_STATUS_FAILED;
        // }
        // if (STATUS_SUCCESS.equals(statusCd)) {
            // if (isNew && STEP_GEMS_APPROVAL.equals(stepCd)) {
                // return AGENT_STATUS_DONE;
            // }
            // if (isNew && STEP_GEMS_REJECT.equals(stepCd)) {
                // return AGENT_STATUS_FAILED;
            // }
            // if (!isNew && STEP_GEMS_RESTORE.equals(stepCd)) {
                // return AGENT_STATUS_DONE;
            // }
        // }
        // return null;
    // }

    // /**
     // * 상태 이력 등록/갱신 직후 IF-06 호출. 호출 실패는 처리 흐름에 영향을 주지 않는다 (로그만 남김).
     // */
    // private void notifyAgentStatus(Map<String, Object> ctx, String stepCd, String statusCd) {
        // if (Boolean.TRUE.equals(ctx.get(AGENT_STATUS_SKIP))) {
            // return;
        // }
        // String agentStatus = agentStatusOf(ctx, stepCd, statusCd);
        // if (agentStatus == null) {
            // return;
        // }
        // String oid = str(ctx.get(PARTREQ_OID));
        // try {
            // Map<String, Object> res = ifClient.sendAgentStatus(oid, agentStatus);
            // String resultCd = res == null ? null : str(res.get(RESULT_CD));
            // if (!isSuccessCode(resultCd)) {
                // LOG.warn("[TRANSFER] IF-06 처리상태 입력 실패 응답 PARTREQ_OID={}, AGENT_STATUS={}, RESULT_CD={}, RESULT_MSG={}",
                        // oid, agentStatus, resultCd, res.get(RESULT_MSG));
            // }
        // } catch (RuntimeException e) {
            // LOG.error("[TRANSFER] IF-06 처리상태 입력 호출 오류 PARTREQ_OID={}, AGENT_STATUS={}", oid, agentStatus, e);
        // }
    // }

    /**
     * INTAKE 실패 이력 기록.
     * STOCK_PROCESS_FCT 는 STOCK_NEW_FCT / STOCK_FU_FCT / STOCK_MAPPED_FCT 에 FK 가 걸려 있으므로,
     * 키 컬럼만으로 부모 행을 만든 뒤(이미 있으면 그대로) INTAKE ERROR 이력을 남긴다.
     * DB 장애 등으로 이것마저 실패하면 애플리케이션 로그에만 남는다.
     */
    public void recordIntakeError(Map<String, Object> ctx, RuntimeException cause) {
        try {
            repository.mergeNewKeyOnly(str(ctx.get(PARTREQ_OID)));
            if (!isBlank(str(ctx.get(FOLLOWUP_ID)))) {
                repository.mergeFuKeyOnly(ctx);
            }
            repository.insertMapped(ctx);
            insertErrorLog(ctx, STEP_INTAKE, STATUS_ERROR, ERR_INTAKE_FAIL, cause.toString());
        } catch (RuntimeException e) {
            LOG.error("[TRANSFER] INTAKE 실패 이력 기록 불가 (DB 확인 필요) PARTREQ_OID={}", ctx.get(PARTREQ_OID), e);
        }
    }

    /* =====================================================================
     * 외부 IF 단계 실행
     * ===================================================================== */

    /**
     * IN_PROGRESS 이력 등록 -> IF 호출 -> 결과로 이력 갱신.
     * <ul>
     *   <li>HTTP 2xx + 성공 RESULT_CD(또는 RESULT_CD 없음) : SUCCESS (IF-02, IF-03, IF-04 는 IF_SUCYN = Y 일 때만 SUCCESS)</li>
     *   <li>실패 RESULT_CD, HTTP 4xx                       : ERROR (상대가 실패로 응답함 -> 반려 대상)</li>
     *   <li>HTTP 5xx, 연결 실패                             : ERROR (상대 장애 -> 반려하지 않음)</li>
     *   <li>응답 대기 중 타임아웃 (상대 처리 여부 모름)     : UNKNOWN</li>
     * </ul>
     * <p>재시도 : 재시도 대상 실패(UNKNOWN, 상대가 응답하지 않은 ERROR, EMS 단계의 ERROR)는 다음 배치 때 다시 호출하고,
     * 같은 PARTREQ_OID / 처리유형 / 단계의 실패 횟수가 최대 재시도 횟수를 넘으면
     * 이력을 ERROR_CONFIRMED 로 갱신하고 종료한다. (ERP 가 실패로 응답해 반려하는 건은 재시도 대상이 아니다)
     * <p>결과 Map : STATUS_CD, RESULT_CD, RESULT_MSG, LOG_ID, STEP_RESPONDED(Boolean)
     * 이력 갱신이 실패하면 IN_PROGRESS 가 남으므로 다음 실행 때 보류 대상이 된다.
     */
    public Map<String, Object> runExternalStep(Map<String, Object> ctx, String stepCd, IfCall call) {
        Long logId = insertLog(ctx, stepCd, STATUS_IN_PROGRESS, null, null, null);

        String status;
        String resultCd = null;
        String resultMsg = null;
        String errCd = null;            // Agent 오류 코드 (ERROR / UNKNOWN)
        boolean responded = false;
        try {
            Map<String, Object> res = call.call();
            if (res == null) {
                res = new HashMap<String, Object>();
            }
            responded = true;
            resultCd  = str(res.get(RESULT_CD));
            resultMsg = str(res.get(RESULT_MSG));
            // 응답에 성공 여부 필드가 있는 IF(IF-02, IF-03, IF-04)는 그 값으로, 나머지는 RESULT_CD 로 판단
            Object success = res.get(IF_SUCCESS);
            boolean ok = success instanceof Boolean ? (Boolean) success : isSuccessCode(resultCd);
            status = ok ? STATUS_SUCCESS : STATUS_ERROR;
            errCd  = STATUS_SUCCESS.equals(status) ? null : ERR_IF_RESULT_FAIL;
        } catch (RestClientResponseException e) {
            // 4xx : 상대가 요청을 거절한 것 -> 반려 대상
            // 5xx : 상대 서버 장애 -> 반려하지 않고 다음 실행 때 재처리
            responded = e.getRawStatusCode() < 500;
            status    = STATUS_ERROR;
            errCd     = e.getRawStatusCode() < 500 ? ERR_IF_HTTP_4XX : ERR_IF_HTTP_5XX;
            resultCd  = String.valueOf(e.getRawStatusCode());
            resultMsg = e.getResponseBodyAsString();
            // IF-02, IF-03, IF-04 : 본문에 EMS 응답코드/메시지가 있으면 그 값을 저장 (HTTP 오류 구분은 AGENT_ERR_CD 로 남는다)
            if (STEP_GEMS_APPROVAL.equals(stepCd) || STEP_GEMS_REJECT.equals(stepCd)
                    || STEP_GEMS_RESTORE.equals(stepCd)) {
                Map<String, Object> ems = TransferIfClient.parseEmsError(e.getResponseBodyAsByteArray());
                if (ems != null) {
                    resultCd  = isBlank(str(ems.get(RESULT_CD))) ? resultCd : str(ems.get(RESULT_CD));
                    resultMsg = str(ems.get(RESULT_MSG));
                }
            }
        } catch (ResourceAccessException e) {
            status    = isReadTimeout(e) ? STATUS_UNKNOWN : STATUS_ERROR;
            errCd     = STATUS_UNKNOWN.equals(status) ? ERR_IF_TIMEOUT : ERR_IF_CONN_FAIL;
            resultMsg = e.getMessage();
        } catch (RuntimeException e) {
            status    = STATUS_ERROR;
            errCd     = ERR_IF_CALL_ERROR;
            resultMsg = e.toString();
        }

        if (!STATUS_SUCCESS.equals(status)) {
            LOG.warn("[TRANSFER] {} {} PARTREQ_OID={}, RESULT_CD={}, RESULT_MSG={}",
                    stepCd, status, ctx.get(PARTREQ_OID), resultCd, resultMsg);
        }
        updateLog(ctx, logId, status, resultCd, resultMsg, null, errCd);

        if (isRetryableFailure(stepCd, status, responded)) {
            int failCnt = repository.countStepFailures(ctx, stepCd);
            if (failCnt > maxRetry) {
                LOG.error("[TRANSFER] {} 재시도 {}회 초과 -> 최종 오류 확정(ERROR_CONFIRMED) PARTREQ_OID={}",
                        stepCd, maxRetry, ctx.get(PARTREQ_OID));
                status = STATUS_ERROR_CONFIRMED;
                updateLog(ctx, logId, status, resultCd, resultMsg, null, errCd);   // 오류 코드는 그대로 유지
            }
        }

        Map<String, Object> result = new HashMap<String, Object>();
        result.put(STATUS_CD, status);
        result.put(RESULT_CD, resultCd);
        result.put(RESULT_MSG, resultMsg);
        result.put(LOG_ID, logId);
        result.put(STEP_RESPONDED, responded);
        return result;
    }

    /**
     * 다음 배치 때 재시도할 실패인지.
     * UNKNOWN(타임아웃)은 항상 재시도 대상이다. ERROR 는 ERP_TRANSFER 가 실패로 응답한 경우(반려 대상)만 제외한다.
     */
    private static boolean isRetryableFailure(String stepCd, String status, boolean responded) {
        if (STATUS_UNKNOWN.equals(status)) {
            return true;
        }
        if (!STATUS_ERROR.equals(status)) {
            return false;
        }
        return !(STEP_ERP_TRANSFER.equals(stepCd) && responded);
    }

    /** 단계 결과 -> 요약 구분 */
    public static String outcome(Map<String, Object> stepResult, String successOutcome) {
        Object status = stepResult.get(STATUS_CD);
        if (STATUS_SUCCESS.equals(status)) {
            return successOutcome;
        }
        if (STATUS_ERROR_CONFIRMED.equals(status)) {
            return OUT_CONFIRMED;
        }
        return STATUS_UNKNOWN.equals(status) ? OUT_UNKNOWN : OUT_ERROR;
    }

    /* =====================================================================
     * IF-03 반려
     * ===================================================================== */

    /**
     * GEMS_REJECT : 반려사유를 EMS 반려사유 필드에 담아 반려 요청 (신규이체만).
     * 반려사유(AGENT_REJT_REASON)는 반려를 결정한 REJECTED 이력에 저장하므로 이 이력에는 저장하지 않는다.
     */
    public String reject(Map<String, Object> ctx, final String reason) {
        final String oid = str(ctx.get(PARTREQ_OID));
        // IF-03 요청 siteid : STOCK_NEW_FCT.REQUEST_SITEID (INTAKE 에서 적재된 값)
        final String requestSiteid = str(repository.selectNewByOid(oid).get(REQUEST_SITEID));
        Map<String, Object> res = runExternalStep(ctx, STEP_GEMS_REJECT, new IfCall() {
            public Map<String, Object> call() {
                return ifClient.rejectTransfer(oid, requestSiteid, reason);
            }
        });
        return outcome(res, OUT_REJECT);
    }

    /**
     * 외부 IF 단계(runExternalStep) 실패 후 처리 (IF-03 2>, 3>).
     * <ul>
     *   <li>ERROR_CONFIRMED (재시도 초과) : 반려하지 않고 종료</li>
     *   <li>UNKNOWN (응답 대기 중 타임아웃) : 상대가 처리했을 수 있으므로 반려하지 않는다 -> UNKNOWN (다음 배치 때 재시도)</li>
     *   <li>상대가 응답하지 않은 ERROR (연결 실패, 5xx 등) : 반려하지 않는다 -> ERROR (다음 배치 때 재시도)</li>
     *   <li>상대가 실패로 응답 : externalReason 문구를 반려사유로 정하고, 실패한 단계의 STOCK_PROCESS_FCT 이력을 REJECTED 로 바꿔 반려사유를 저장한다.
     *       신규이체는 이어서 EMS 에 반려 요청을 보내고, 후속처리는 EMS 로 보내지 않고 이력에만 남긴다.</li>
     * </ul>
     */
    public String rejectOnStepFailure(Map<String, Object> ctx, Map<String, Object> stepResult,
                                      String msgCd, String defaultMsg) {
        String status = str(stepResult.get(STATUS_CD));
        if (STATUS_ERROR_CONFIRMED.equals(status)) {
            return OUT_CONFIRMED;
        }
        if (STATUS_UNKNOWN.equals(status)) {
            return OUT_UNKNOWN;
        }
        if (!Boolean.TRUE.equals(stepResult.get(STEP_RESPONDED))) {
            return OUT_ERROR;
        }

        String resultMsg = str(stepResult.get(RESULT_MSG));
        String reason = externalReason(str(stepResult.get(RESULT_CD)), resultMsg, msgCd, defaultMsg);

        // 실패한 단계 이력을 REJECTED 로 바꾸고 반려사유 저장 (응답코드/메시지는 그대로)
        Object logId = stepResult.get(LOG_ID);
        if (logId != null) {
            updateLog(ctx, Long.valueOf(logId.toString()), STATUS_REJECTED, str(stepResult.get(RESULT_CD)), resultMsg, reason);
        }
        return rejectOrRecord(ctx, reason);
    }

    /**
     * IF 응답 업무 반려의 반려사유 (STOCK_MSG_MAP_MST MSG_TYPE_CD = EXTERNAL).
     *   1) 응답코드(RESULT_CD, HTTP 4xx 는 HTTP 상태코드)로 등록된 문구
     *   2) 상대가 보낸 응답 메시지
     *   3) 단계별 문구 (ERP_FAIL / REVERSE_FAIL, 없으면 기본 문구)
     */
    private String externalReason(String resultCd, String resultMsg, String msgCd, String defaultMsg) {
        String mapped = isBlank(resultCd) ? null : message(MSG_TYPE_EXTERNAL, resultCd, null);
        if (!isBlank(mapped)) {
            return mapped;
        }
        return isBlank(resultMsg) ? message(MSG_TYPE_EXTERNAL, msgCd, defaultMsg) : resultMsg;
    }

    /** 신규이체는 EMS 에 반려 요청, 후속처리(반품, 택배 0건)는 전송하지 않고 이력에만 저장 */
    public String rejectOrRecord(Map<String, Object> ctx, String reason) {
        if (PROCESS_TYPE_NEW_TRANSFER.equals(ctx.get(PROCESS_TYPE_CD))) {
            return reject(ctx, reason);
        }
        LOG.info("[FOLLOW-UP] 반려사유 이력 저장만 함 (EMS 전송 안 함) PARTREQ_OID={}, 사유={}", ctx.get(PARTREQ_OID), reason);
        return OUT_REJECT;
    }

    /** STOCK_MSG_MAP_MST 메시지 문구 (MSG_TYPE_CD 지정. 없거나 조회 실패면 기본 문구) */
    public String message(String msgTypeCd, String msgCd, String defaultText) {
        try {
            String text = repository.selectMessage(msgTypeCd, msgCd);
            return isBlank(text) ? defaultText : text;
        } catch (RuntimeException e) {
            LOG.warn("[TRANSFER] 메시지 마스터 조회 실패 MSG_TYPE_CD={}, MSG_CD={}", msgTypeCd, msgCd, e);
            return defaultText;
        }
    }

    /* =====================================================================
     * IF-02 / IF-04 To Bin 요청
     * ===================================================================== */

    /**
     * IF-02 이체승인용 To Bin : '-' 로 나눈 세 번째 자리 값을 8 로 바꾼다.
     * 예) TB-01-1-55 -> TB-01-8-55
     * 자리가 모자라면 IllegalArgumentException.
     */
    public static String toApprovalBin(String toBin) {
        if (isBlank(toBin)) {
            throw new IllegalArgumentException("To Bin 없음");
        }
        String[] seg = toBin.split(BIN_DELIMITER, -1);
        if (seg.length <= APPROVAL_BIN_SEGMENT_IDX) {
            throw new IllegalArgumentException("To Bin 형식 오류 (세 번째 자리 없음): " + toBin);
        }
        seg[APPROVAL_BIN_SEGMENT_IDX] = APPROVAL_BIN_SEGMENT_VALUE;
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < seg.length; i++) {
            if (i > 0) {
                sb.append(BIN_DELIMITER);
            }
            sb.append(seg[i]);
        }
        return sb.toString();
    }

    /**
     * IF-02 / IF-04 요청 구성 : STOCK_NEW_FCT 원본 행 값에 이동수량과 To Bin 을 덮어쓴다.
     */
    public static Map<String, Object> buildBinRequest(Map<String, Object> newRow, BigDecimal qty, String toBin) {
        Map<String, Object> req = new LinkedHashMap<String, Object>();
        for (String k : BIN_REQUEST_FIELDS) {
            req.put(k, newRow.get(k));
        }
        req.put(TRANS_QTY, qty);
        req.put(TO_BIN, toBin);
        return req;
    }

    /* ---------------- util ---------------- */

    private static boolean isSuccessCode(String resultCd) {
        return isBlank(resultCd) || SUCCESS_RESULT_CODES.contains(resultCd.toUpperCase());
    }

    /** 요청은 보냈으나 응답을 못 받은 경우 (connect timeout 은 제외) */
    private static boolean isReadTimeout(Throwable e) {
        for (Throwable t = e; t != null; t = t.getCause()) {
            if (t instanceof SocketTimeoutException) {
                String m = t.getMessage();
                return m == null || !m.toLowerCase().contains("connect");
            }
        }
        return false;
    }
}
