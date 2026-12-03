package pur.transfer;

import java.math.BigDecimal;
import java.net.SocketTimeoutException;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClientResponseException;

import static pur.transfer.TransferConst.*;

/**
 * 재고이체 청구목록 처리 및 이체정보 전달 메인 프로세스 (PROCESS_TYPE_CD = NEW_TRANSFER).
 *
 * <pre>
 * [IF-1] EMS 청구목록 조회 -> 응답 없음이면 종료
 * 건별:
 *   (중복/재처리 판단) STOCK_PROCESS_FCT 기처리 이력 확인
 *      - 승인완료 or 반려이력 있음      : 중복 -> GEMS_REJECT
 *      - ERP 이체 처리중/결과미확인     : 자동처리 보류 (수동확인)
 *      - ERP 이체 성공, EMS 승인 미완료 : GEMS_APPROVAL 만 재시도
 *      - 그 외 (이력 없음, ERP 전 단계 오류) : 신규 처리
 *   INTAKE         STOCK_NEW_FCT 적재 + STOCK_MAPPED_FCT 헤더 생성 (FK 부모 행)
 *   (기반려)       TRANS_REJT_REASON 존재 -> GEMS_REJECT
 *   STOCK_MAPPING  가용재고 = 총재고 - 라인재고
 *                  가용 >= 요청 : 전량이체, 가용 < 요청 : GEMS_REJECT (부분이체 없음)
 *   ERP_MAPPING    필드/코드 매핑 -> STOCK_MAPPED_FCT 의 PI_* 컬럼 갱신
 *   ERP_TRANSFER   [IF-6] ERP 이체정보 전달
 *   GEMS_APPROVAL  [IF-2] EMS To Bin 변경 및 이체승인
 *   GEMS_REJECT    [IF-3] EMS 반려
 * </pre>
 *
 * 단계마다 STOCK_PROCESS_FCT 에 이력을 남긴다.
 * 외부 IF 호출 전 IN_PROGRESS 로 먼저 기록하고, 결과에 따라 SUCCESS / ERROR / UNKNOWN 으로 갱신한다.
 * 외부 호출이 섞여 있으므로 @Transactional 로 묶지 않는다 (이력이 즉시 커밋되어야 함).
 */
@Service
public class TransferAgentService {

    private static final Logger LOG = LoggerFactory.getLogger(TransferAgentService.class);

    private static final int MAX_MSG_LEN = 1000;

    /* 처리 결과 구분 (요약 집계용) */
    private static final String OUT_FULL      = "FULL";
    private static final String OUT_RESUME    = "RESUME";
    private static final String OUT_REJECT    = "REJECT";
    private static final String OUT_DUPLICATE = "DUPLICATE";
    private static final String OUT_HOLD      = "HOLD";
    private static final String OUT_SKIP      = "SKIP";
    private static final String OUT_ERROR     = "ERROR";
    private static final String OUT_UNKNOWN   = "UNKNOWN";

    @Autowired
    private TransferIfClient ifClient;

    @Autowired
    private TransferRepository repository;

    /* 필드 매핑 마스터로 채워지지 않을 때 쓰는 ERP 기본값 */
    @Value("${transfer.erp.default.PI_BWTAR:}")
    private String defaultBwtar;
    @Value("${transfer.erp.default.PI_EKGRP:}")
    private String defaultEkgrp;
    @Value("${transfer.erp.default.PI_EKORG:}")
    private String defaultEkorg;
    @Value("${transfer.erp.default.PI_ZZPURCHASER_ID:}")
    private String defaultPurchaserId;

    /* [TEMP] 청구목록 조회 경로 : IF(기본, 1번 IF 호출) / DB(STOCK_NEW_FCT_EMS 조회) */
    private static final String REQUEST_LIST_SOURCE_DB = "DB";
    @Value("${transfer.test.request-list-source:IF}")
    private String requestListSource;

    /** 외부 IF 호출 */
    private interface IfCall {
        Map<String, Object> call();
    }

    /* =====================================================================
     * 메인 프로세스
     * ===================================================================== */
    public Map<String, Object> runTransferProcess() {
        Map<String, Object> summary = new LinkedHashMap<String, Object>();
        for (String k : new String[] {"TOTAL", OUT_FULL, OUT_RESUME, OUT_REJECT,
                OUT_DUPLICATE, OUT_HOLD, OUT_SKIP, OUT_ERROR, OUT_UNKNOWN}) {
            summary.put(k, 0);
        }

        // [IF-1] 재고 이체 청구목록 조회 (테스트 모드면 STOCK_NEW_FCT_EMS 조회)
        List<Map<String, Object>> list = getTransferRequestList();
        if (list == null || list.isEmpty()) {
            LOG.info("[TRANSFER] 이체 청구목록 없음. 프로세스 종료");
            summary.put("RESULT", "NO_DATA");
            return summary;
        }
        summary.put("TOTAL", list.size());

        // 필드 매핑 마스터는 실행당 1회만 조회
        List<Map<String, Object>> fieldMaps = repository.selectFieldMapList();

        Set<String> seenOids = new HashSet<String>();
        for (Map<String, Object> item : list) {
            String oid = str(item.get(PARTREQ_OID));
            try {
                increase(summary, processItem(item, oid, seenOids, fieldMaps));
            } catch (Exception e) {
                LOG.error("[TRANSFER] 처리 오류 PARTREQ_OID={}", oid, e);
                increase(summary, OUT_ERROR);
            }
        }

        summary.put("RESULT", "DONE");
        LOG.info("[TRANSFER] 처리 결과 {}", summary);
        return summary;
    }

    /**
     * 청구목록 조회.
     * [TEMP] 1번 IF 연동 전에는 transfer.test.request-list-source=DB 로 두고
     *        STOCK_NEW_FCT_EMS 테이블을 EMS 응답 대신 사용한다.
     *        EMS 연동 완료 후 분기와 requestListSource 필드를 지우고 ifClient 호출만 남긴다.
     */
    private List<Map<String, Object>> getTransferRequestList() {
        if (REQUEST_LIST_SOURCE_DB.equalsIgnoreCase(requestListSource)) {
            LOG.warn("[TRANSFER][TEST] 1번 IF 대신 STOCK_NEW_FCT_EMS 테이블에서 청구목록 조회");
            return repository.selectTestEmsRequestList();
        }
        return ifClient.getTransferRequestList();
    }

    /** 청구 1건 : 중복/재처리 판단 후 분기 */
    private String processItem(Map<String, Object> item, String oid, Set<String> seenOids,
                               List<Map<String, Object>> fieldMaps) {
        if (isBlank(oid)) {
            throw new IllegalArgumentException("PARTREQ_OID 누락: " + item);
        }

        // 같은 응답 안의 중복 : 같은 OID 로 반려를 보내면 앞 건까지 반려되므로 건너뛴다
        if (!seenOids.add(oid)) {
            LOG.warn("[TRANSFER] 응답 내 중복 PARTREQ_OID={} -> 건너뜀", oid);
            return OUT_SKIP;
        }

        Map<String, Object> prior = repository.selectPriorState(oid);
        String erpDoneProcessId = str(prior.get("ERP_DONE_PROCESS_ID"));
        int erpPendingCnt   = toInt(prior.get("ERP_PENDING_CNT"));
        int approvalDoneCnt = toInt(prior.get("APPROVAL_DONE_CNT"));
        int rejectCnt       = toInt(prior.get("REJECT_CNT"));

        // 1) 이미 승인 완료 or 반려 처리된 건 -> 중복 반려
        if (approvalDoneCnt > 0 || rejectCnt > 0) {
            Map<String, Object> ctx = newContext(oid, repository.nextProcessId());
            repository.insertMapped(ctx);   // STOCK_PROCESS_FCT FK 부모 행
            String reason = message(MSG_CD_DUPLICATE, DEFAULT_MSG_DUPLICATE);
            insertLog(ctx, STEP_INTAKE, STATUS_REJECTED, null, reason, reason);
            String out = reject(ctx, reason);
            return OUT_REJECT.equals(out) ? OUT_DUPLICATE : out;
        }

        // 2) ERP 이체 결과 미확인 -> 이중 이체 위험, 자동처리 보류
        if (erpPendingCnt > 0) {
            LOG.warn("[TRANSFER] ERP 이체 처리중/결과미확인 이력 존재 -> 보류 (수동확인 필요) PARTREQ_OID={}", oid);
            return OUT_HOLD;
        }

        // 3) ERP 이체는 성공, EMS 승인만 미완료 -> 승인 재시도
        if (erpDoneProcessId != null) {
            return resumeApproval(item, oid, erpDoneProcessId);
        }

        // 4) 신규 처리 (이력 없음 or ERP 이체 전 단계에서 실패했던 건)
        return processNew(item, oid, fieldMaps);
    }

    /** 신규이체 처리 : INTAKE -> STOCK_MAPPING -> ERP_MAPPING -> ERP_TRANSFER -> GEMS_APPROVAL */
    private String processNew(Map<String, Object> item, final String oid, List<Map<String, Object>> fieldMaps) {
        Map<String, Object> ctx = newContext(oid, repository.nextProcessId());

        /* ---------- INTAKE : STOCK_NEW_FCT 적재 + STOCK_MAPPED_FCT 헤더 생성 ---------- */
        // FK 때문에 STOCK_NEW_FCT -> STOCK_MAPPED_FCT(헤더) 를 먼저 만들어야 STOCK_PROCESS_FCT 이력을 남길 수 있다.
        Map<String, Object> newRow;
        try {
            newRow = normalizeNew(item);
            repository.mergeNew(newRow);
            repository.insertMapped(ctx);
        } catch (RuntimeException e) {
            // 다음 실행 때 신규로 재처리된다 (INTAKE ERROR 는 중복/보류 판단에 쓰이지 않음)
            LOG.error("[TRANSFER] INTAKE 실패 PARTREQ_OID={}", oid, e);
            recordIntakeError(ctx, e);
            return OUT_ERROR;
        }
        Long logId = insertLog(ctx, STEP_INTAKE, STATUS_SUCCESS, null, null, null);

        /* ---------- 기반려 건 ---------- */
        String gemsRejectReason = str(newRow.get(TRANS_REJT_REASON));
        if (!isBlank(gemsRejectReason)) {
            LOG.info("[TRANSFER] 기반려 청구 -> 반려 PARTREQ_OID={}, 사유={}", oid, gemsRejectReason);
            return reject(ctx, gemsRejectReason);
        }

        /* ---------- STOCK_MAPPING : 가용재고 확인 ---------- */
        logId = insertLog(ctx, STEP_STOCK_MAPPING, STATUS_IN_PROGRESS, null, null, null);

        BigDecimal totalStock = toDecimal(newRow.get(CURBAL));
        BigDecimal lineStock  = toDecimal(newRow.get(LINE_INV));
        BigDecimal reqQty     = toDecimal(newRow.get(TRANS_QTY));
        BigDecimal availQty   = totalStock.subtract(lineStock);
        String stockMsg = "총재고=" + plain(totalStock) + ", 라인재고=" + plain(lineStock)
                + ", 가용재고=" + plain(availQty) + ", 요청수량=" + plain(reqQty);

        if (reqQty.signum() <= 0) {
            String reason = message(MSG_CD_INVALID_QTY, DEFAULT_MSG_INVALID_QTY);
            updateLog(logId, STATUS_REJECTED, null, stockMsg, reason);
            return reject(ctx, reason);
        }
        if (availQty.signum() <= 0) {
            String reason = message(MSG_CD_NO_STOCK, DEFAULT_MSG_NO_STOCK);
            updateLog(logId, STATUS_REJECTED, null, stockMsg, reason);
            return reject(ctx, reason);
        }

        // 전량 이체만 처리한다. 가용재고가 요청수량보다 적으면 부분이체 없이 반려한다.
        if (availQty.compareTo(reqQty) < 0) {
            String reason = message(MSG_CD_SHORT_STOCK, DEFAULT_MSG_SHORT_STOCK);
            updateLog(logId, STATUS_REJECTED, null, stockMsg, reason);
            return reject(ctx, reason);
        }
        updateLog(logId, STATUS_SUCCESS, null, stockMsg, null);

        /* ---------- ERP_MAPPING : ERP 변환 및 FCT 적재 ---------- */
        logId = insertLog(ctx, STEP_ERP_MAPPING, STATUS_IN_PROGRESS, null, null, null);
        Map<String, Object> mapped;
        try {
            mapped = buildErpMapped(ctx, newRow, availQty, fieldMaps);
            repository.updateMapped(mapped);
        } catch (RuntimeException e) {
            LOG.error("[TRANSFER] ERP 변환 실패 PARTREQ_OID={}", oid, e);
            updateLog(logId, STATUS_ERROR, null, e.getMessage(), null);
            return OUT_ERROR;
        }
        updateLog(logId, STATUS_SUCCESS, null, null, null);

        /* ---------- ERP_TRANSFER : [IF-6] ERP 이체정보 전달 ---------- */
        final Map<String, Object> erpRequest = toErpRequest(mapped);
        Map<String, Object> erpResult = runExternalStep(ctx, STEP_ERP_TRANSFER, null, new IfCall() {
            public Map<String, Object> call() {
                return ifClient.sendTransferToErp(erpRequest);
            }
        });
        if (!STATUS_SUCCESS.equals(erpResult.get(STATUS_CD))) {
            // ERROR : 다음 실행 때 신규로 재처리, UNKNOWN : 수동확인 전까지 보류
            return outcome(erpResult, null);
        }

        /* ---------- GEMS_APPROVAL : [IF-2] EMS To Bin 변경 및 이체승인 ---------- */
        return approve(ctx, oid, newRow.get(TO_BIN), OUT_FULL);
    }

    /**
     * INTAKE 실패 이력 기록.
     * STOCK_PROCESS_FCT 는 STOCK_NEW_FCT / STOCK_MAPPED_FCT 에 FK 가 걸려 있으므로,
     * 원본 적재가 실패했으면 키 컬럼만으로 부모 행을 만든 뒤 INTAKE ERROR 이력을 남긴다.
     * (데이터 길이·형식 오류처럼 원본 값 때문에 실패한 경우는 키만으로 적재 가능)
     * DB 장애 등으로 이것마저 실패하면 애플리케이션 로그에만 남는다.
     */
    private void recordIntakeError(Map<String, Object> ctx, RuntimeException cause) {
        try {
            repository.mergeNewKeyOnly(ctx);  // STOCK_NEW_FCT 부모 행 (이미 있으면 그대로)
            repository.insertMapped(ctx);     // STOCK_MAPPED_FCT 헤더 (INTAKE 에서 만들기 전에 실패했으므로 없음)
            insertLog(ctx, STEP_INTAKE, STATUS_ERROR, null, cause.toString(), null);
        } catch (RuntimeException e) {
            LOG.error("[TRANSFER] INTAKE 실패 이력 기록 불가 (DB 확인 필요) PARTREQ_OID={}", ctx.get(PARTREQ_OID), e);
        }
    }

    /** ERP 이체는 끝났는데 EMS 승인이 실패했던 건 : 같은 PROCESS_ID 로 승인만 재시도 */
    private String resumeApproval(Map<String, Object> item, String oid, String processId) {
        Map<String, Object> ctx = newContext(oid, processId);
        Map<String, Object> mapped = repository.selectMappedByProcessId(processId);
        if (mapped == null) {
            LOG.error("[TRANSFER] 승인 재시도 불가 - 변환 데이터 없음 PROCESS_ID={}", processId);
            insertLog(ctx, STEP_GEMS_APPROVAL, STATUS_ERROR, null, "STOCK_MAPPED_FCT 데이터 없음", null);
            return OUT_ERROR;
        }
        LOG.info("[TRANSFER] EMS 승인 재시도 PARTREQ_OID={}, PROCESS_ID={}", oid, processId);
        return approve(ctx, oid, item.get(TO_BIN), OUT_RESUME);
    }

    /** GEMS_APPROVAL : [IF-2] */
    private String approve(Map<String, Object> ctx, final String oid, final Object toBin,
                           String successOutcome) {
        Map<String, Object> res = runExternalStep(ctx, STEP_GEMS_APPROVAL, null, new IfCall() {
            public Map<String, Object> call() {
                return ifClient.approveTransfer(oid, toBin);
            }
        });
        return outcome(res, successOutcome);
    }

    /** GEMS_REJECT : [IF-3] */
    private String reject(Map<String, Object> ctx, final String reason) {
        final String oid = str(ctx.get(PARTREQ_OID));
        Map<String, Object> res = runExternalStep(ctx, STEP_GEMS_REJECT, reason, new IfCall() {
            public Map<String, Object> call() {
                return ifClient.rejectTransfer(oid, reason);
            }
        });
        return outcome(res, OUT_REJECT);
    }

    /* =====================================================================
     * ERP 변환
     * ===================================================================== */

    /**
     * STOCK_FIELD_MAP_MST(ERP 필드 <- EMS 필드, 1:1 매핑 필드) 로 1차 매핑한 뒤
     * STOCK_CODE_MAP_MST 코드로 매핑하는 4개 필드(PI_FWER, PI_FLGO, PI_TWER, PI_TLGO)를 채우고,
     * 이체수량을 확정값으로 덮어쓴다.
     */
    private Map<String, Object> buildErpMapped(Map<String, Object> ctx, Map<String, Object> newRow,
                                               BigDecimal availQty,
                                               List<Map<String, Object>> fieldMaps) {
        // 매핑 원천값 : 원본 필드 + Agent 계산 필드
        Map<String, Object> source = new HashMap<String, Object>(newRow);
        source.put(AVAIL_STOCK_QTY, availQty);

        Map<String, Object> mapped = new LinkedHashMap<String, Object>();
        mapped.put(PROCESS_ID, ctx.get(PROCESS_ID));
        mapped.put(PARTREQ_OID, ctx.get(PARTREQ_OID));

        // 1) 필드 매핑
        if (fieldMaps != null) {
            for (Map<String, Object> fm : fieldMaps) {
                String erpField  = str(fm.get(ERP_FIELD_NM));
                String gemsField = str(fm.get(GEMS_FIELD_NM));
                if (!isBlank(erpField) && !isBlank(gemsField)) {
                    mapped.put(erpField, source.get(gemsField));
                }
            }
        }

        // 2) 코드 매핑 (1:1 매핑이 아닌 필드) : STOCK_CODE_MAP_MST
        //    From 창고(LOCATION = GEMS_LOCATION) 행 -> PI_FWER = ERP_PLANT, PI_FLGO = ERP_SL
        //    To 사업장(TO_SITEID = GEMS_TO_SITEID) 행 -> PI_TWER = ERP_PLANT, PI_TLGO = ERP_SL
        String gemsLocation = str(newRow.get(LOCATION));
        String gemsToSiteid = str(newRow.get(TO_SITEID));
        Map<String, Object> fromCode = pickCodeMap(
                repository.selectCodeMapByLocation(gemsLocation), GEMS_LOCATION, gemsLocation);
        Map<String, Object> toCode = pickCodeMap(
                repository.selectCodeMapBySiteid(gemsToSiteid), GEMS_TO_SITEID, gemsToSiteid);
        mapped.put(PI_FWER, fromCode.get(ERP_PLANT));
        mapped.put(PI_FLGO, fromCode.get(ERP_SL));
        mapped.put(PI_TWER, toCode.get(ERP_PLANT));
        mapped.put(PI_TLGO, toCode.get(ERP_SL));

        // 3) 기본값
        putIfBlank(mapped, PI_BWTAR, defaultBwtar);
        putIfBlank(mapped, PI_EKGRP, defaultEkgrp);
        putIfBlank(mapped, PI_EKORG, defaultEkorg);
        putIfBlank(mapped, PI_ZZPURCHASER_ID, defaultPurchaserId);

        // 4) 필수값 확인
        for (String k : ERP_REQUIRED_FIELDS) {
            if (isBlank(str(mapped.get(k)))) {
                throw new IllegalStateException("ERP 필수값 누락: " + k);
            }
        }
        return mapped;
    }

    /** 코드 매핑 조회 결과가 정확히 1건인지 확인 (없거나 ERP 코드가 여러 개면 ERP_MAPPING ERROR) */
    private static Map<String, Object> pickCodeMap(List<Map<String, Object>> rows, String keyName, String keyValue) {
        if (isBlank(keyValue)) {
            throw new IllegalStateException("코드 매핑 키 누락: " + keyName);
        }
        if (rows == null || rows.isEmpty()) {
            throw new IllegalStateException("코드 매핑 없음 (STOCK_CODE_MAP_MST) " + keyName + "=" + keyValue);
        }
        if (rows.size() > 1) {
            throw new IllegalStateException("코드 매핑 중복 (STOCK_CODE_MAP_MST) " + keyName + "=" + keyValue
                    + " -> ERP 창고/사업장 값이 " + rows.size() + "종류");
        }
        return rows.get(0);
    }

    private Map<String, Object> toErpRequest(Map<String, Object> mapped) {
        Map<String, Object> req = new LinkedHashMap<String, Object>();
        for (String k : ERP_REQUEST_FIELDS) {
            req.put(k, mapped.get(k));
        }
        return req;
    }

    /* =====================================================================
     * 외부 IF 단계 실행 + 상태 이력
     * ===================================================================== */

    /**
     * IN_PROGRESS 이력 등록 -> IF 호출 -> 결과로 이력 갱신.
     * <ul>
     *   <li>HTTP 2xx + 성공 RESULT_CD(또는 RESULT_CD 없음) : SUCCESS</li>
     *   <li>실패 RESULT_CD, HTTP 오류, 연결 실패           : ERROR</li>
     *   <li>응답 대기 중 타임아웃 (상대 처리 여부 모름)     : UNKNOWN</li>
     * </ul>
     * 이력 갱신이 실패하면 IN_PROGRESS 가 남으므로 다음 실행 때 보류 대상이 된다.
     */
    private Map<String, Object> runExternalStep(Map<String, Object> ctx, String stepCd,
                                                String gemsReqReason, IfCall call) {
        Long logId = insertLog(ctx, stepCd, STATUS_IN_PROGRESS, null, null, gemsReqReason);

        String status;
        String resultCd = null;
        String resultMsg = null;
        try {
            Map<String, Object> res = call.call();
            if (res == null) {
                res = new HashMap<String, Object>();
            }
            resultCd  = str(res.get(RESULT_CD));
            resultMsg = str(res.get(RESULT_MSG));
            status = isSuccessCode(resultCd) ? STATUS_SUCCESS : STATUS_ERROR;
        } catch (RestClientResponseException e) {
            status    = STATUS_ERROR;
            resultCd  = String.valueOf(e.getRawStatusCode());
            resultMsg = e.getResponseBodyAsString();
        } catch (ResourceAccessException e) {
            status    = isReadTimeout(e) ? STATUS_UNKNOWN : STATUS_ERROR;
            resultMsg = e.getMessage();
        } catch (RuntimeException e) {
            status    = STATUS_ERROR;
            resultMsg = e.toString();
        }

        if (!STATUS_SUCCESS.equals(status)) {
            LOG.warn("[TRANSFER] {} {} PARTREQ_OID={}, RESULT_CD={}, RESULT_MSG={}",
                    stepCd, status, ctx.get(PARTREQ_OID), resultCd, resultMsg);
        }
        updateLog(logId, status, resultCd, resultMsg, gemsReqReason);

        Map<String, Object> result = new HashMap<String, Object>();
        result.put(STATUS_CD, status);
        result.put(RESULT_CD, resultCd);
        result.put(RESULT_MSG, resultMsg);
        return result;
    }

    private Map<String, Object> newContext(String oid, String processId) {
        Map<String, Object> ctx = new HashMap<String, Object>();
        ctx.put(PROCESS_ID, processId);
        ctx.put(PARTREQ_OID, oid);
        ctx.put(PROCESS_TYPE_CD, PROCESS_TYPE_NEW_TRANSFER);
        return ctx;
    }

    private Long insertLog(Map<String, Object> ctx, String stepCd, String statusCd,
                           String resultCd, String resultMsg, String gemsReqReason) {
        Map<String, Object> log = new HashMap<String, Object>(ctx);
        log.put(STEP_CD, stepCd);
        log.put(STATUS_CD, statusCd);
        log.put(RESULT_CD, resultCd);
        log.put(RESULT_MSG, cut(resultMsg));
        log.put(GEMS_REQ_REASON, cut(gemsReqReason));
        return repository.insertProcessLog(log);
    }

    private void updateLog(Long logId, String statusCd, String resultCd, String resultMsg,
                           String gemsReqReason) {
        Map<String, Object> log = new HashMap<String, Object>();
        log.put(LOG_ID, logId);
        log.put(STATUS_CD, statusCd);
        log.put(RESULT_CD, resultCd);
        log.put(RESULT_MSG, cut(resultMsg));
        log.put(GEMS_REQ_REASON, cut(gemsReqReason));
        repository.updateProcessLog(log);
    }

    /** 단계 결과 -> 요약 구분 */
    private static String outcome(Map<String, Object> stepResult, String successOutcome) {
        Object status = stepResult.get(STATUS_CD);
        if (STATUS_SUCCESS.equals(status)) {
            return successOutcome;
        }
        return STATUS_UNKNOWN.equals(status) ? OUT_UNKNOWN : OUT_ERROR;
    }

    /* =====================================================================
     * 5번 IF : 후속처리 (반품, 택배 0건) 대상 조회
     * ===================================================================== */
    public List<Map<String, Object>> getFollowUpTargets(Map<String, Object> param) {
        return ifClient.getFollowUpTargets(param);
    }

    /* =====================================================================
     * util
     * ===================================================================== */

    /**
     * STOCK_NEW_FCT 적재용으로 정규화.
     * Number 컬럼은 BigDecimal 로 바꾸고(null 은 null 유지), 처리유형 코드는 NEW_TRANSFER 로 고정한다.
     */
    private static Map<String, Object> normalizeNew(Map<String, Object> item) {
        Map<String, Object> newRow = new HashMap<String, Object>(item);
        for (String k : NEW_NUMBER_FIELDS) {
            Object v = item.get(k);
            newRow.put(k, v == null || v.toString().trim().isEmpty() ? null : toDecimal(v));
        }
        newRow.put(PROCESS_TYPE_CD, PROCESS_TYPE_NEW_TRANSFER);
        return newRow;
    }

    private String message(String msgCd, String defaultText) {
        try {
            String text = repository.selectMessage(MSG_TYPE_REJECT, msgCd);
            return isBlank(text) ? defaultText : text;
        } catch (RuntimeException e) {
            LOG.warn("[TRANSFER] 메시지 마스터 조회 실패 MSG_CD={}", msgCd, e);
            return defaultText;
        }
    }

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

    /** 재고수량(Number) -> BigDecimal. null/빈값은 0 */
    private static BigDecimal toDecimal(Object v) {
        if (v == null) {
            return BigDecimal.ZERO;
        }
        if (v instanceof BigDecimal) {
            return (BigDecimal) v;
        }
        if (v instanceof Number) {
            return new BigDecimal(v.toString());
        }
        String s = v.toString().trim().replace(",", "");
        return s.isEmpty() ? BigDecimal.ZERO : new BigDecimal(s);
    }

    private static int toInt(Object v) {
        return v instanceof Number ? ((Number) v).intValue() : (v == null ? 0 : Integer.parseInt(v.toString()));
    }

    private static String plain(BigDecimal v) {
        return v.stripTrailingZeros().toPlainString();
    }

    private static void putIfBlank(Map<String, Object> map, String key, String value) {
        if (isBlank(str(map.get(key))) && !isBlank(value)) {
            map.put(key, value);
        }
    }

    private static String str(Object v) {
        return v == null ? null : v.toString().trim();
    }

    private static boolean isBlank(String s) {
        return s == null || s.isEmpty();
    }

    private static String cut(String s) {
        return s == null || s.length() <= MAX_MSG_LEN ? s : s.substring(0, MAX_MSG_LEN);
    }

    private static void increase(Map<String, Object> summary, String key) {
        Object cur = summary.get(key);
        summary.put(key, (cur instanceof Integer ? (Integer) cur : 0) + 1);
    }
}
