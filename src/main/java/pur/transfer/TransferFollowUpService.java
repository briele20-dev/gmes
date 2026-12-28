package pur.transfer;

import java.math.BigDecimal;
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

import static pur.transfer.TransferConst.*;
import static pur.transfer.TransferUtils.*;

/**
 * 후속처리 (반품, 택배 0개 수량) 프로세스 : PROCESS_TYPE_CD = RETURN / ZERO_DELIVERY.
 *
 * <pre>
 * [IF-5] EMS 후속처리 대상 조회 (1분 주기, TransferScheduler) -> 응답 없음이면 종료
 * 건별:
 *   (처리유형 판단)  택배 0개 : YE_DELIVERYQTY = 0 -> ZERO_DELIVERY
 *                    반품     : YE_RTNQTY > 0     -> RETURN
 *                    둘 다 아니면 처리 대상 아님 (SKIP)
 *   (처리대상 확인)  같은 PARTREQ_OID + 처리유형의 이력
 *      - ERROR_CONFIRMED 이력 / To Bin 원복 완료 / 반려 이력 : 종료 건 -> 대상 아님 (반려하지 않음)
 *      - ERP 역이체 / To Bin 원복이 IN_PROGRESS 로 남음 : 처리중 -> 보류
 *      - ERP 역이체 성공, To Bin 원복 미완료     : GEMS_RESTORE 만 재시도
 *      - ERP 역이체 / EMS 반려가 ERROR, UNKNOWN  : 같은 PROCESS_ID 로 그 단계만 재시도 (최대 2회)
 *      - 그 외                                  : 신규 처리
 *   INTAKE                   STOCK_FU_FCT 적재 + STOCK_MAPPED_FCT 헤더 생성
 *   ORIGINAL_TRANSFER_CHECK  원이체(NEW_TRANSFER, ERP 이체 성공) 조회. 없으면 GEMS_REJECT
 *   ERP_MAPPING              원이체 변환값의 From/To 역변환 + 역이체 수량 -> STOCK_MAPPED_FCT 갱신
 *                            실패하면 GEMS_REJECT
 *   ERP_TRANSFER             [IF-7] ERP 역이체 요청
 *                            실패 응답 -> 응답 메시지(없으면 메시지 마스터 문구)로 GEMS_REJECT
 *   GEMS_RESTORE             [IF-4] EMS To Bin 원복 요청
 *   GEMS_REJECT              [IF-3] EMS 반려
 * </pre>
 */
@Service
public class TransferFollowUpService {

    private static final Logger LOG = LoggerFactory.getLogger(TransferFollowUpService.class);

    @Autowired
    private TransferIfClient ifClient;

    @Autowired
    private TransferRepository repository;

    @Autowired
    private TransferLockSupport lockSupport;

    @Autowired
    private TransferStepSupport step;

    /* [TEMP] 후속처리 대상 조회 경로 : IF(기본, 5번 IF 호출) / DB(STOCK_FU_FCT_EMS 조회) */
    private static final String FOLLOWUP_SOURCE_DB = "DB";
    @Value("${transfer.test.followup-source:IF}")
    private String followUpSource;

    /**
     * 후속처리 대상 조회 (컨트롤러의 대상 조회 엔드포인트도 사용).
     * [TEMP] 5번 IF 연동 전에는 transfer.test.followup-source=DB 로 두고
     *        STOCK_FU_FCT_EMS 테이블을 EMS 응답 대신 사용한다.
     *        EMS 연동 완료 후 분기와 followUpSource 필드를 지우고 ifClient 호출만 남긴다.
     */
    public List<Map<String, Object>> getFollowUpTargets() {
        if (FOLLOWUP_SOURCE_DB.equalsIgnoreCase(followUpSource)) {
            LOG.warn("[FOLLOW-UP][TEST] 5번 IF 대신 STOCK_FU_FCT_EMS 테이블에서 후속처리 대상 조회");
            return repository.selectTestFollowUpList();
        }
        return ifClient.getFollowUpTargets();
    }

    /* =====================================================================
     * 메인 프로세스
     * ===================================================================== */
    public Map<String, Object> runFollowUpProcess(String execType) {
        // 배치/챗봇/다중 서버 동시 실행 방지 : DB 락을 못 잡으면 기다리지 않고 ALREADY_RUNNING 반환
        String token = lockSupport.tryAcquire(LOCK_FOLLOWUP, execType);
        if (token == null) {
            return lockSupport.alreadyRunning(LOCK_FOLLOWUP);
        }
        try {
            return executeFollowUpProcess(token);
        } finally {
            lockSupport.release(LOCK_FOLLOWUP, token);
        }
    }

    private Map<String, Object> executeFollowUpProcess(String lockToken) {
        Map<String, Object> summary = new LinkedHashMap<String, Object>();
        for (String k : new String[] {"TOTAL", OUT_RESTORED, OUT_RESUME, OUT_REJECT,
                OUT_DUPLICATE, OUT_HOLD, OUT_SKIP, OUT_ERROR, OUT_UNKNOWN, OUT_CONFIRMED}) {
            summary.put(k, 0);
        }

        // [IF-5] 후속처리 대상 조회
        List<Map<String, Object>> list = getFollowUpTargets();
        if (list == null || list.isEmpty()) {
            LOG.debug("[FOLLOW-UP] 후속처리 대상 없음");
            summary.put("RESULT", "NO_DATA");
            return summary;
        }
        summary.put("TOTAL", list.size());

        Set<String> seenKeys = new HashSet<String>();
        for (Map<String, Object> item : list) {
            // 건마다 락 만료 시각 연장. 락을 잃었으면 중복 방지를 위해 중단
            if (!lockSupport.renew(LOCK_FOLLOWUP, lockToken)) {
                LOG.error("[FOLLOW-UP] 실행 락을 잃어 처리를 중단합니다. 처리 결과 {}", summary);
                summary.put("RESULT", RESULT_LOCK_LOST);
                return summary;
            }
            String oid = str(item.get(PARTREQ_OID));
            try {
                increase(summary, processItem(item, oid, seenKeys));
            } catch (Exception e) {
                LOG.error("[FOLLOW-UP] 처리 오류 PARTREQ_OID={}", oid, e);
                increase(summary, OUT_ERROR);
            }
        }

        summary.put("RESULT", "DONE");
        LOG.info("[FOLLOW-UP] 처리 결과 {}", summary);
        return summary;
    }

    /** 후속처리 1건 : 처리유형 판단, 처리대상 확인 후 분기 */
    private String processItem(Map<String, Object> item, String oid, Set<String> seenKeys) {
        if (isBlank(oid)) {
            throw new IllegalArgumentException("PARTREQ_OID 누락: " + item);
        }

        // 1> 처리유형 판단
        String processType = classify(item);
        if (processType == null) {
            LOG.info("[FOLLOW-UP] 처리 대상 아님 (택배수량 0 아님, 반품수량 0) PARTREQ_OID={}", oid);
            return OUT_SKIP;
        }
        if (!seenKeys.add(oid + "|" + processType)) {
            LOG.warn("[FOLLOW-UP] 응답 내 중복 PARTREQ_OID={}, 유형={} -> 건너뜀", oid, processType);
            return OUT_SKIP;
        }

        // 1> 처리대상 확인 : 중복, 처리중
        Map<String, Object> prior = repository.selectPriorState(oid, processType);
        String erpDoneProcessId = str(prior.get("ERP_DONE_PROCESS_ID"));
        int erpPendingCnt     = toInt(prior.get("ERP_PENDING_CNT"));
        int restoreDoneCnt    = toInt(prior.get("RESTORE_DONE_CNT"));
        int restorePendingCnt = toInt(prior.get("RESTORE_PENDING_CNT"));
        int rejectedCnt       = toInt(prior.get("REJECTED_CNT"));   // 반려 이력 (후속처리는 EMS 전송 없이 이력만 저장)
        int confirmedCnt      = toInt(prior.get("CONFIRMED_CNT"));

        if (confirmedCnt > 0) {
            LOG.info("[FOLLOW-UP] 최종 오류 확정(ERROR_CONFIRMED) 건 -> 건너뜀 PARTREQ_OID={}, 유형={}", oid, processType);
            return OUT_SKIP;
        }
        if (restoreDoneCnt > 0 || rejectedCnt > 0) {
            LOG.info("[FOLLOW-UP] 이미 처리된 건 (원복 완료 또는 반려) PARTREQ_OID={}, 유형={}", oid, processType);
            return OUT_DUPLICATE;
        }
        if (erpPendingCnt > 0 || restorePendingCnt > 0) {
            LOG.warn("[FOLLOW-UP] 역이체/원복 처리중 이력 존재 -> 보류 (수동확인 필요) PARTREQ_OID={}, 유형={}",
                    oid, processType);
            return OUT_HOLD;
        }
        if (erpDoneProcessId != null) {
            return resumeRestore(oid, processType, erpDoneProcessId);
        }
        // 직전 ERP 역이체 / EMS 반려가 ERROR, UNKNOWN(타임아웃) -> 같은 PROCESS_ID 로 그 단계만 재시도
        Map<String, Object> retry = repository.selectRetryTarget(oid, processType);
        if (retry != null) {
            return retryStep(oid, processType, retry);
        }
        return processNew(item, oid, processType);
    }

    /**
     * 처리유형 판단.
     * 택배 0개 : YE_DELIVERYQTY = 0 (값이 없으면 0 으로 보지 않는다)
     * 반품     : YE_RTNQTY > 0
     * 둘 다 해당하면 택배 0개(전량 역이체)를 우선한다.
     */
    static String classify(Map<String, Object> item) {
        BigDecimal deliveryQty = toDecimalOrNull(item.get(YE_DELIVERYQTY));
        if (deliveryQty != null && deliveryQty.signum() == 0) {
            return PROCESS_TYPE_ZERO_DELIVERY;
        }
        BigDecimal returnQty = toDecimalOrNull(item.get(YE_RTNQTY));
        if (returnQty != null && returnQty.signum() > 0) {
            return PROCESS_TYPE_RETURN;
        }
        return null;
    }

    /** 신규 후속처리 : INTAKE -> ORIGINAL_TRANSFER_CHECK -> ERP_MAPPING -> ERP_TRANSFER(역이체) -> GEMS_RESTORE */
    private String processNew(Map<String, Object> item, String oid, String processType) {
        String followupId = repository.nextFollowupId();
        Map<String, Object> ctx = step.newContext(oid, repository.nextProcessId(), processType, followupId);

        /* ---------- INTAKE : STOCK_FU_FCT 적재 + STOCK_MAPPED_FCT 헤더 생성 ---------- */
        // FK : STOCK_FU_FCT.PARTREQ_OID -> STOCK_NEW_FCT. 원이체가 없는 건도 반려 이력을 남기려고
        //      STOCK_NEW_FCT 행이 없으면 키만으로 만든다 (있으면 그대로).
        Map<String, Object> fuRow;
        try {
            fuRow = normalizeFu(item, followupId, processType);
            repository.mergeNewKeyOnly(oid);
            repository.insertFu(fuRow);
            repository.insertMapped(ctx);
        } catch (RuntimeException e) {
            LOG.error("[FOLLOW-UP] INTAKE 실패 PARTREQ_OID={}", oid, e);
            step.recordIntakeError(ctx, e);
            return OUT_ERROR;
        }
        Long intakeLogId = step.insertLog(ctx, STEP_INTAKE, STATUS_IN_PROGRESS, null, null, null);   // IF-06 : P 처리중
        step.updateLog(ctx, intakeLogId, STATUS_SUCCESS, null, null, null);

        /* ---------- ORIGINAL_TRANSFER_CHECK : 원이체 존재여부 ---------- */
        Long logId = step.insertLog(ctx, STEP_ORIGINAL_TRANSFER_CHECK, STATUS_IN_PROGRESS, null, null, null);
        Map<String, Object> original = repository.selectOriginalTransfer(oid);
        if (original == null) {
            String reason = step.message(MSG_TYPE_INTERNAL, MSG_CD_ORIGINAL_TRANSFER_CHECK, DEFAULT_MSG_ORIGINAL_TRANSFER_CHECK);
            step.updateLog(ctx, logId, STATUS_REJECTED, null, "ERP 이체 성공한 신규이체(NEW_TRANSFER) 이력 없음 (" + reason + ")", reason);
            return step.rejectOrRecord(ctx, reason);   // 후속 건 : EMS 전송 안 함, 이력에만 저장
        }
        step.updateLog(ctx, logId, STATUS_SUCCESS, null, "원이체 PROCESS_ID=" + original.get(PROCESS_ID), null);

        /* ---------- ERP_MAPPING : From/To 역변환 + 역이체 수량 ---------- */
        logId = step.insertLog(ctx, STEP_ERP_MAPPING, STATUS_IN_PROGRESS, null, null, null);
        Map<String, Object> reverse;
        try {
            reverse = buildReverseMapped(ctx, original, fuRow, processType);
            repository.updateMapped(reverse);
        } catch (RuntimeException e) {
            LOG.error("[FOLLOW-UP] 역이체 변환 실패 PARTREQ_OID={}", oid, e);
            String reason = step.message(MSG_TYPE_INTERNAL, MSG_CD_MAPPING_FAIL, DEFAULT_MSG_MAPPING_FAIL);
            step.updateLog(ctx, logId, STATUS_REJECTED, null, e.getMessage(), reason);
            return step.rejectOrRecord(ctx, reason);   // 후속 건 : EMS 전송 안 함, 이력에만 저장
        }
        step.updateLog(ctx, logId, STATUS_SUCCESS, null,
                "역이체 " + reverse.get(PI_FWER) + "/" + reverse.get(PI_FLGO) + " -> "
                        + reverse.get(PI_TWER) + "/" + reverse.get(PI_TLGO)
                        + ", 수량=" + plain(toDecimal(reverse.get(PI_MENGE))), null);

        /* ---------- ERP_TRANSFER : [IF-7] ERP 역이체 요청 ---------- */
        final Map<String, Object> erpRequest = TransferService.toErpRequest(reverse);
        Map<String, Object> erpResult = step.runExternalStep(ctx, STEP_ERP_TRANSFER,
                new TransferStepSupport.IfCall() {
                    public Map<String, Object> call() {
                        return ifClient.sendTransferToErp(erpRequest);
                    }
                });
        if (!STATUS_SUCCESS.equals(erpResult.get(STATUS_CD))) {
            // 6> 역이체 실패 응답 -> 반려 (응답코드의 EXTERNAL 문구, 없으면 응답 메시지)
            //    연결 실패 : ERROR (다음 실행 때 재처리), 응답 타임아웃 : UNKNOWN (보류)
            return step.rejectOnStepFailure(ctx, erpResult, MSG_CD_REVERSE_FAIL, DEFAULT_MSG_REVERSE_FAIL);
        }

        /* ---------- STOCK_RESTORE_FCT : 역이체 성공 시 원복 팩트 저장 ---------- */
        if (!saveRestoreFact(ctx, oid, toDecimal(reverse.get(PI_MENGE)))) {
            return OUT_ERROR;   // 적재 실패 -> IF-04 호출 안 함, 다음 실행 때 적재부터 재처리 (resumeRestore)
        }

        /* ---------- GEMS_RESTORE : [IF-04] ERP 역이체 성공 + STOCK_RESTORE_FCT 적재 후 EMS 재고 원복 요청 ---------- */
        return restore(ctx, oid, toDecimal(reverse.get(PI_MENGE)), OUT_RESTORED);
    }

    /**
     * 실패(ERROR / UNKNOWN)했던 ERP_TRANSFER(역이체), GEMS_REJECT 재시도 (다음 배치 때 1회씩).
     * 실패 횟수가 최대 재시도 횟수를 넘으면 TransferStepSupport.runExternalStep 에서 ERROR_CONFIRMED 로 확정한다.
     */
    private String retryStep(String oid, String processType, Map<String, Object> retry) {
        String processId = str(retry.get(PROCESS_ID));
        String stepCd    = str(retry.get(STEP_CD));
        Map<String, Object> ctx = step.newContext(oid, processId, processType, str(retry.get(FOLLOWUP_ID)));
        LOG.info("[FOLLOW-UP] {} 재시도 PARTREQ_OID={}, PROCESS_ID={}", stepCd, oid, processId);

        // 후속처리는 EMS 반려를 보내지 않으므로 GEMS_REJECT 재시도 대상이 없다 (ERP_TRANSFER 만)

        // ERP_TRANSFER : 저장해 둔 역이체 변환 데이터(STOCK_MAPPED_FCT)로 다시 요청
        Map<String, Object> mapped = repository.selectMappedByProcessId(processId);
        if (mapped == null) {
            LOG.error("[FOLLOW-UP] 역이체 재시도 불가 - 변환 데이터 없음 PROCESS_ID={}", processId);
            step.insertErrorLog(ctx, STEP_ERP_TRANSFER, STATUS_ERROR_CONFIRMED, ERR_DATA_NOT_FOUND, "STOCK_MAPPED_FCT 데이터 없음");
            return OUT_CONFIRMED;
        }
        final Map<String, Object> erpRequest = TransferService.toErpRequest(mapped);
        Map<String, Object> erpResult = step.runExternalStep(ctx, STEP_ERP_TRANSFER,
                new TransferStepSupport.IfCall() {
                    public Map<String, Object> call() {
                        return ifClient.sendTransferToErp(erpRequest);
                    }
                });
        if (!STATUS_SUCCESS.equals(erpResult.get(STATUS_CD))) {
            return step.rejectOnStepFailure(ctx, erpResult, MSG_CD_REVERSE_FAIL, DEFAULT_MSG_REVERSE_FAIL);
        }
        if (!saveRestoreFact(ctx, oid, toDecimal(mapped.get(PI_MENGE)))) {
            return OUT_ERROR;
        }
        return restore(ctx, oid, toDecimal(mapped.get(PI_MENGE)), OUT_RESUME);
    }

    /**
     * STOCK_RESTORE_FCT 저장 : [IF-7] ERP 역이체 응답 성공 시점.
     * IF-04(EMS 재고 원복 요청)는 이 적재가 끝난 뒤에만 호출한다. 적재에 실패하면 false 를 돌려주고,
     * 원복 요청은 보내지 않는다 (ERP 역이체는 끝났으므로 다음 실행 때 resumeRestore 가 적재부터 다시 한다.
     * FOLLOWUP_ID 로 다시 저장해도 같은 행을 갱신한다).
     */
    private boolean saveRestoreFact(Map<String, Object> ctx, String oid, BigDecimal qty) {
        try {
            // FOLLOWUP_ID / PARTREQ_OID / PROCESS_ID : 역이체 STOCK_MAPPED_FCT 행
            Map<String, Object> mapped = repository.selectMappedByProcessId(str(ctx.get(PROCESS_ID)));
            if (mapped == null) {
                throw new IllegalStateException("STOCK_MAPPED_FCT 데이터 없음 PROCESS_ID=" + ctx.get(PROCESS_ID));
            }
            Map<String, Object> newRow = repository.selectNewByOid(oid);
            if (newRow == null) {
                throw new IllegalStateException("STOCK_NEW_FCT 원이체 데이터 없음 PARTREQ_OID=" + oid);
            }
            Map<String, Object> row = new HashMap<String, Object>();
            row.put(FOLLOWUP_ID, mapped.get(FOLLOWUP_ID));
            row.put(PARTREQ_OID, mapped.get(PARTREQ_OID));
            row.put(PROCESS_ID, mapped.get(PROCESS_ID));
            row.put(TRANS_QTY, qty);
            // TO_SITEID : 역이체로 재고가 돌아가는 사업장 = 원이체의 From 사업장(REQUEST_SITEID)
            // 컬럼 추가 전에 적재된 원이체는 값이 없다. ERP 역이체는 이미 끝났으므로 NULL 로 저장하고 원복은 계속한다
            String requestSiteid = str(newRow.get(REQUEST_SITEID));
            if (isBlank(requestSiteid)) {
                LOG.warn("[FOLLOW-UP] 원이체 REQUEST_SITEID 없음 -> STOCK_RESTORE_FCT.TO_SITEID 를 NULL 로 저장 PARTREQ_OID={}", oid);
            }
            row.put(TO_SITEID, requestSiteid);
            // TO_BIN : 원복(IF-04) 때 보내는 변경 Bin (세 번째 자리 8). 변환 불가면 NULL 로 저장하고 원복 단계에서 오류 처리
            try {
                row.put(TO_BIN, TransferStepSupport.toApprovalBin(str(newRow.get(TO_BIN))));
            } catch (IllegalArgumentException e) {
                LOG.warn("[FOLLOW-UP] 변경 Bin 계산 불가 TO_BIN={}", newRow.get(TO_BIN));
            }
            row.put(TO_BASKET, newRow.get(TO_BASKET));
            row.put(TRANS_COST, newRow.get(TRANS_COST));
            row.put(TRANS_REQBY_NM, newRow.get(TRANS_REQBY_NM));
            repository.mergeRestore(row);
            return true;
        } catch (RuntimeException e) {
            LOG.error("[FOLLOW-UP] STOCK_RESTORE_FCT 저장 실패 -> IF-04 원복 요청 보류 FOLLOWUP_ID={}", ctx.get(FOLLOWUP_ID), e);
            return false;
        }
    }

    /**
     * ERP 역이체는 끝났는데 원복 팩트 적재 또는 To Bin 원복이 실패했던 건 : 같은 PROCESS_ID 로 적재부터 다시 한다.
     * 이미 적재된 건은 같은 행을 갱신한다 (FOLLOWUP_ID 당 1건).
     */
    private String resumeRestore(String oid, String processType, String processId) {
        Map<String, Object> mapped = repository.selectMappedByProcessId(processId);
        Map<String, Object> ctx = step.newContext(oid, processId, processType,
                mapped == null ? null : str(mapped.get(FOLLOWUP_ID)));
        if (mapped == null) {
            LOG.error("[FOLLOW-UP] 원복 재시도 불가 - 변환 데이터 없음 PROCESS_ID={}", processId);
            return OUT_ERROR;
        }
        LOG.info("[FOLLOW-UP] To Bin 원복 재시도 PARTREQ_OID={}, PROCESS_ID={}", oid, processId);
        if (!saveRestoreFact(ctx, oid, toDecimal(mapped.get(PI_MENGE)))) {
            return OUT_ERROR;   // 적재 실패 -> IF-04 호출 안 함, 다음 실행 때 다시 적재부터
        }
        return restore(ctx, oid, toDecimal(mapped.get(PI_MENGE)), OUT_RESUME);
    }

    /**
     * GEMS_RESTORE : [IF-04] EMS 재고 원복 요청 (반품 / 택배 0수량 건의 ERP 역이체 성공, STOCK_RESTORE_FCT 적재 후).
     * 원이체 STOCK_NEW_FCT 값에 역이체 수량과 '변경한 To Bin'(세 번째 자리 8) 을 담아 보낸다.
     * 원복 실패는 반려하지 않는다 (ERP 역이체가 이미 끝났으므로) -> 다음 실행 때 원복만 재시도.
     */
    private String restore(Map<String, Object> ctx, String oid, BigDecimal qty, String successOutcome) {
        Map<String, Object> newRow = repository.selectNewByOid(oid);
        if (newRow == null) {
            step.insertErrorLog(ctx, STEP_GEMS_RESTORE, STATUS_ERROR, ERR_DATA_NOT_FOUND, "STOCK_NEW_FCT 원이체 데이터 없음");
            return OUT_ERROR;
        }
        String changedBin;
        try {
            changedBin = TransferStepSupport.toApprovalBin(str(newRow.get(TO_BIN)));
        } catch (IllegalArgumentException e) {
            step.insertErrorLog(ctx, STEP_GEMS_RESTORE, STATUS_ERROR, ERR_BIN_CONVERT_FAIL, e.getMessage());
            return OUT_ERROR;
        }
        final Map<String, Object> req = TransferStepSupport.buildBinRequest(newRow, qty, changedBin);
        Map<String, Object> res = step.runExternalStep(ctx, STEP_GEMS_RESTORE,
                new TransferStepSupport.IfCall() {
                    public Map<String, Object> call() {
                        return ifClient.restoreToBin(req);
                    }
                });
        return TransferStepSupport.outcome(res, successOutcome);
    }

    /* =====================================================================
     * 역이체 변환
     * ===================================================================== */

    /**
     * 원이체 STOCK_MAPPED_FCT(ERP 에 실제로 보낸 값)를 기준으로 역이체 요청을 만든다.
     * <ul>
     *   <li>From/To 역변환 : PI_FWER <-> PI_TWER, PI_FLGO <-> PI_TLGO</li>
     *   <li>역이체 수량    : 택배 0개 = 원이체 수량 전량, 반품 = YE_RTNQTY</li>
     *   <li>나머지 필드(PI_MATNR, PI_BWTAR 등)는 원이체 값 그대로</li>
     * </ul>
     * 수량이 0 이하이거나 원이체 수량보다 크면, 또는 필수값이 없으면 예외 -> 반려.
     */
    private static Map<String, Object> buildReverseMapped(Map<String, Object> ctx, Map<String, Object> original,
                                                          Map<String, Object> fuRow, String processType) {
        Map<String, Object> mapped = new LinkedHashMap<String, Object>();
        for (String k : ERP_REQUEST_FIELDS) {
            mapped.put(k, original.get(k));
        }
        mapped.put(PROCESS_ID, ctx.get(PROCESS_ID));
        mapped.put(PARTREQ_OID, ctx.get(PARTREQ_OID));

        // From/To 역변환
        mapped.put(PI_FWER, original.get(PI_TWER));
        mapped.put(PI_FLGO, original.get(PI_TLGO));
        mapped.put(PI_TWER, original.get(PI_FWER));
        mapped.put(PI_TLGO, original.get(PI_FLGO));

        // 역이체 수량
        BigDecimal originalQty = toDecimal(original.get(PI_MENGE));
        BigDecimal reverseQty = PROCESS_TYPE_ZERO_DELIVERY.equals(processType)
                ? originalQty
                : toDecimal(fuRow.get(YE_RTNQTY));
        if (reverseQty.signum() <= 0) {
            throw new IllegalStateException("역이체 수량 오류: " + plain(reverseQty));
        }
        if (reverseQty.compareTo(originalQty) > 0) {
            throw new IllegalStateException("역이체 수량(" + plain(reverseQty) + ")이 원이체 수량("
                    + plain(originalQty) + ")보다 큼");
        }
        mapped.put(PI_MENGE, reverseQty);

        TransferService.checkErpRequired(mapped);
        return mapped;
    }

    /** STOCK_FU_FCT 적재용 : Number 컬럼 BigDecimal, 일시 컬럼 Timestamp 변환 + 후속처리 키 */
    private static Map<String, Object> normalizeFu(Map<String, Object> item, String followupId, String processType) {
        Map<String, Object> fuRow = new HashMap<String, Object>(item);
        for (String k : FU_NUMBER_FIELDS) {
            fuRow.put(k, toDecimalOrNull(item.get(k)));
        }
        convertDateTimes(fuRow, FU_DATETIME_FIELDS);
        fuRow.put(FOLLOWUP_ID, followupId);
        fuRow.put(PROCESS_TYPE_CD, processType);
        return fuRow;
    }
}
