package pur.transfer;

import java.math.BigDecimal;
import java.util.ArrayList;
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
 * 재고이체 청구목록 처리 및 이체정보 전달 메인 프로세스 (PROCESS_TYPE_CD = NEW_TRANSFER).
 *
 * <pre>
 * [IF-1] EMS 청구목록 조회 -> 응답 없음이면 종료
 * 건별:
 *   (중복/재처리 판단) STOCK_PROCESS_FCT 기처리 이력 확인
 *      - 승인완료 or 반려이력 있음      : 중복 -> GEMS_REJECT
 *      - ERROR_CONFIRMED 이력 있음      : 재시도 초과로 종료된 건 -> 건너뜀
 *      - ERP 이체 IN_PROGRESS 로 남음   : 자동처리 보류 (수동확인)
 *      - ERP 이체 성공, EMS 승인 미완료 : GEMS_APPROVAL 만 재시도
 *      - ERP 이체 / EMS 반려가 ERROR, UNKNOWN : 같은 PROCESS_ID 로 그 단계만 재시도 (최대 2회)
 *      - 그 외 (이력 없음, ERP 전 단계 오류) : 신규 처리
 *   INTAKE         STOCK_NEW_FCT 적재 + STOCK_MAPPED_FCT 헤더 생성 (FK 부모 행)
 *   (기반려)       TRANS_REJT_REASON 존재 -> 처리 대상 제외 (SKIP, INTAKE 적재/이력/EMS 반려 요청 없음)
 *   ※ 기반려 확인은 INTAKE 보다 먼저 한다
 *   STOCK_CHECK  가용재고 = 총재고 - 라인재고
 *                  가용 >= 요청 : 전량이체, 가용 < 요청 : GEMS_REJECT (부분이체 없음)
 *   ERP_MAPPING    필드/코드 매핑 -> STOCK_MAPPED_FCT 의 PI_* 컬럼 갱신
 *   ERP_TRANSFER   [IF-7] ERP 이체정보 전달
 *                  실패 응답 -> 응답 메시지(없으면 메시지 마스터 문구)로 GEMS_REJECT
 *   GEMS_APPROVAL  [IF-2] EMS To Bin 변경(세 번째 자리 8) 및 이체승인
 *   GEMS_REJECT    [IF-3] EMS 반려
 * </pre>
 *
 * 단계마다 STOCK_PROCESS_FCT 에 이력을 남긴다 (TransferStepSupport).
 * 외부 호출이 섞여 있으므로 @Transactional 로 묶지 않는다 (이력이 즉시 커밋되어야 함).
 */
@Service
public class TransferService {

    private static final Logger LOG = LoggerFactory.getLogger(TransferService.class);

    @Autowired
    private TransferIfClient ifClient;

    @Autowired
    private TransferRepository repository;

    @Autowired
    private TransferLockSupport lockSupport;

    @Autowired
    private TransferStepSupport step;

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

    /* =====================================================================
     * 메인 프로세스
     * ===================================================================== */
    /**
     * @param execType 실행유형 : EXEC_TYPE_BATCH (스케줄러) / EXEC_TYPE_MANUAL (챗봇 즉시 실행 요청)
     */
    public Map<String, Object> runTransferProcess(String execType) {
        return runTransferProcess(execType, null);
    }

    /**
     * @param params 실행 조건 (선택). "partreq_oids"(List) 가 있으면 그 PARTREQ_OID 건만 이체 처리하고,
     *               나머지 건(PENDING 등)은 건너뛰어 다음 배치에서 처리한다. 없으면 전체 처리.
     */
    public Map<String, Object> runTransferProcess(String execType, Map<String, Object> params) {
        // 배치/챗봇/다중 서버 동시 실행 방지 : DB 락을 못 잡으면 기다리지 않고 ALREADY_RUNNING 반환
        String token = lockSupport.tryAcquire(LOCK_TRANSFER, execType);
        if (token == null) {
            return lockSupport.alreadyRunning(LOCK_TRANSFER);
        }
        try {
            Map<String, Object> summary = newSummary();
            List<Map<String, Object>> list = fetchNewRequests(summary);
            if (list == null) {
                return summary;
            }
            return processRequests(execType, list, partreqOidsOf(params), token, summary);
        } finally {
            lockSupport.release(LOCK_TRANSFER, token);
        }
    }

    /** params 의 partreq_oids -> Set. 없거나 비어 있으면 null (전체 처리) */
    private static Set<String> partreqOidsOf(Map<String, Object> params) {
        Object v = params == null ? null : params.get("partreq_oids");
        if (!(v instanceof java.util.Collection)) {
            return null;
        }
        Set<String> oids = new java.util.LinkedHashSet<String>();
        for (Object o : (java.util.Collection<?>) v) {
            String oid = str(o);
            if (!isBlank(oid)) {
                oids.add(oid.trim());
            }
        }
        return oids.isEmpty() ? null : oids;
    }

    /** 처리 건수 요약 초기값 */
    Map<String, Object> newSummary() {
        Map<String, Object> summary = new LinkedHashMap<String, Object>();
        for (String k : new String[] {"TOTAL", EXCLUDED_IN_LIST, EXCLUDED_RECEIVED, SKIPPED_PENDING,
                OUT_FULL, OUT_RESUME, OUT_REJECT,
                OUT_DUPLICATE, OUT_HOLD, OUT_SKIP, OUT_ERROR, OUT_UNKNOWN, OUT_CONFIRMED}) {
            summary.put(k, 0);
        }
        return summary;
    }

    /**
     * [IF-1] 청구목록 조회 + 중복 검증 (수신 내 중복, 기접수 제외).
     * 청구목록이 없으면 summary 에 RESULT=NO_DATA 를 넣고 null 을 반환한다.
     */
    List<Map<String, Object>> fetchNewRequests(Map<String, Object> summary) {
        // [IF-1] 재고 이체 청구목록 조회 (테스트 모드면 STOCK_NEW_FCT_EMS 조회)
        List<Map<String, Object>> list = getTransferRequestList();
        if (list == null || list.isEmpty()) {
            LOG.info("[TRANSFER] 이체 청구목록 없음. 프로세스 종료");
            summary.put("RESULT", "NO_DATA");
            return null;
        }
        summary.put("TOTAL", list.size());

        // 중복 검증 : 수신 목록 내 중복, Agent 기접수 건은 처리 대상에서 제외 (신규 미처리 건만 처리)
        return filterNewRequests(list, summary);
    }

    /**
     * 락을 이미 잡은 상태에서 목록을 건별로 처리한다 (락 해제는 호출 측).
     * @param onlyOids 값이 있으면 이 PARTREQ_OID 건만 처리하고 나머지는 건너뛴다 (SKIPPED_PENDING)
     */
    Map<String, Object> processRequests(String execType, List<Map<String, Object>> list, Set<String> onlyOids,
                                        String lockToken, Map<String, Object> summary) {
        // 필드 매핑 마스터는 실행당 1회만 조회
        List<Map<String, Object>> fieldMaps = repository.selectFieldMapList();

        Set<String> seenOids = new HashSet<String>();
        for (Map<String, Object> item : list) {
            // 건마다 락 만료 시각 연장. 락을 잃었으면(만료 후 다른 실행이 선점) 중복 방지를 위해 중단
            if (!lockSupport.renew(LOCK_TRANSFER, lockToken)) {
                LOG.error("[TRANSFER] 실행 락을 잃어 처리를 중단합니다. 처리 결과 {}", summary);
                summary.put("RESULT", RESULT_LOCK_LOST);
                return summary;
            }
            String oid = str(item.get(PARTREQ_OID));
            // 즉시 실행 요청 : 요청하지 않은 건(PENDING 등)은 그대로 두고 다음 배치에서 처리
            if (onlyOids != null && !onlyOids.contains(oid)) {
                increase(summary, SKIPPED_PENDING);
                continue;
            }
            try {
                increase(summary, processItem(item, oid, seenOids, fieldMaps, execType));
            } catch (Exception e) {
                LOG.error("[TRANSFER] 처리 오류 PARTREQ_OID={}", oid, e);
                increase(summary, OUT_ERROR);
            }
        }

        summary.put("RESULT", "DONE");
        LOG.info("[TRANSFER] 처리 결과 {}", summary);
        return summary;
    }

    /* =====================================================================
     * IF-1 수신 후 중복 검증 (groupKey = REQNUM + WONO + ITEMNUM + TO_SITEID)
     * ===================================================================== */
    /**
     * 수신 목록에서 신규 미처리 건만 남긴다. 제외 건은 EMS 반려, 상태 이력 없이 로그만 남긴다.
     * 1) 수신 데이터 내 중복 : 같은 groupKey 가 PARTREQ_OID 를 달리해 다시 나오면, 목록 순서상 먼저 나온 건만 남긴다.
     * 2) Agent 기접수 : STOCK_NEW_FCT 에 같은 groupKey 이면서 PARTREQ_OID 가 다른 행이 있으면 제외한다.
     *    (같은 PARTREQ_OID 는 재시도/승인 재시도/중복 청구 반려 판단이 processItem 에서 따로 처리하므로 제외하지 않는다)
     * groupKey 4개 중 하나라도 비어 있으면 중복 판단을 할 수 없어 두 검증 모두 건너뛴다 (PARTREQ_OID 기준 기존 로직).
     */
    List<Map<String, Object>> filterNewRequests(List<Map<String, Object>> list, Map<String, Object> summary) {
        List<Map<String, Object>> kept = new ArrayList<Map<String, Object>>(list.size());
        Map<String, String> firstOidByKey = new HashMap<String, String>();   // groupKey -> 먼저 나온 PARTREQ_OID
        int inList = 0;
        int received = 0;
        for (Map<String, Object> item : list) {
            String oid = str(item.get(PARTREQ_OID));
            String key = groupKeyOf(item);
            if (key == null || isBlank(oid)) {
                if (key == null) {
                    LOG.warn("[TRANSFER] groupKey 값 누락 -> 중복 검증 건너뜀 PARTREQ_OID={}", oid);
                }
                kept.add(item);
                continue;
            }
            // 1) 수신 데이터 내 중복
            String firstOid = firstOidByKey.get(key);
            if (firstOid != null && !firstOid.equals(oid)) {
                LOG.info("[TRANSFER] 수신 목록 내 중복 -> 제외 PARTREQ_OID={}, 먼저 나온 PARTREQ_OID={}, groupKey={}",
                        oid, firstOid, key);
                inList++;
                continue;
            }
            // 2) Agent 기접수 (같은 groupKey, 다른 PARTREQ_OID)
            if (firstOid == null) {
                int cnt = repository.countReceivedByGroupKey(str(item.get(REQNUM)), str(item.get(WONO)),
                        str(item.get(ITEMNUM)), str(item.get(TO_SITEID)), oid);
                if (cnt > 0) {
                    LOG.info("[TRANSFER] 이미 접수된 이체요청 -> 제외 PARTREQ_OID={}, groupKey={}", oid, key);
                    received++;
                    continue;
                }
                firstOidByKey.put(key, oid);
            }
            kept.add(item);
        }
        summary.put(EXCLUDED_IN_LIST, inList);
        summary.put(EXCLUDED_RECEIVED, received);
        return kept;
    }

    /** 중복 판단 키 : REQNUM|WONO|ITEMNUM|TO_SITEID. 하나라도 비어 있으면 null */
    static String groupKeyOf(Map<String, Object> item) {
        StringBuilder sb = new StringBuilder();
        for (String f : new String[] {REQNUM, WONO, ITEMNUM, TO_SITEID}) {
            String v = str(item.get(f));
            if (isBlank(v)) {
                return null;
            }
            if (sb.length() > 0) {
                sb.append('|');
            }
            sb.append(v.trim());
        }
        return sb.toString();
    }

    /**
     * 챗봇 수신 : 청구 1건을 STOCK_PROCESS_FCT 에 INTAKE / PENDING (처리 대기)으로 저장한다.
     * 이체 처리는 하지 않는다. STOCK_NEW_FCT.EXEC_TYPE_CD 는 비워 두고, 실제 이체 처리를 시작할 때 채워진다.
     * 이미 이력이 있는 건(PENDING 포함)은 저장하지 않는다.
     * @return 새로 저장했으면 true
     */
    boolean receivePending(Map<String, Object> item) {
        String oid = str(item.get(PARTREQ_OID));
        if (isBlank(oid)) {
            LOG.warn("[TRANSFER] PARTREQ_OID 누락 -> 수신 건너뜀 {}", item);
            return false;
        }
        if (isPreRejected(item)) {
            LOG.info("[TRANSFER] 기반려 청구 -> 수신 제외 PARTREQ_OID={}", oid);
            return false;
        }
        Map<String, Object> prior = repository.selectPriorState(oid, PROCESS_TYPE_NEW_TRANSFER);
        if (toInt(prior.get("TOTAL_CNT")) > 0) {
            LOG.info("[TRANSFER] 이미 처리 이력이 있는 건 -> 수신 건너뜀 PARTREQ_OID={}", oid);
            return false;
        }
        Map<String, Object> ctx = newContext(oid, repository.nextProcessId());
        try {
            Map<String, Object> newRow = normalizeNew(item);
            newRow.put(EXEC_TYPE_CD, null);   // 이체 처리 시작 때 BATCH / MANUAL 로 채워진다
            repository.mergeNew(newRow);
            repository.insertMapped(ctx);
            step.insertLog(ctx, STEP_INTAKE, STATUS_PENDING, null, null, null);
            return true;
        } catch (RuntimeException e) {
            LOG.error("[TRANSFER] 수신(PENDING 저장) 실패 PARTREQ_OID={}", oid, e);
            return false;
        }
    }

    /**
     * 청구목록 조회.
     * [TEMP] 1번 IF 연동 전에는 transfer.test.request-list-source=DB 로 두고
     *        STOCK_NEW_FCT_EMS 테이블을 EMS 응답 대신 사용한다.
     *        EMS 연동 완료 후 분기와 requestListSource 필드를 지우고 ifClient 호출만 남긴다.
     */
    List<Map<String, Object>> getTransferRequestList() {
        if (REQUEST_LIST_SOURCE_DB.equalsIgnoreCase(requestListSource)) {
            LOG.warn("[TRANSFER][TEST] 1번 IF 대신 STOCK_NEW_FCT_EMS 테이블에서 청구목록 조회");
            return repository.selectTestEmsRequestList();
        }
        return ifClient.getTransferRequestList();
    }

    /** 청구 1건 : 중복/재처리 판단 후 분기 */
    private String processItem(Map<String, Object> item, String oid, Set<String> seenOids,
                               List<Map<String, Object>> fieldMaps, String execType) {
        if (isBlank(oid)) {
            throw new IllegalArgumentException("PARTREQ_OID 누락: " + item);
        }

        // 같은 응답 안의 중복 : 같은 OID 로 반려를 보내면 앞 건까지 반려되므로 건너뛴다
        if (!seenOids.add(oid)) {
            LOG.warn("[TRANSFER] 응답 내 중복 PARTREQ_OID={} -> 건너뜀", oid);
            return OUT_SKIP;
        }

        Map<String, Object> prior = repository.selectPriorState(oid, PROCESS_TYPE_NEW_TRANSFER);
        String erpDoneProcessId = str(prior.get("ERP_DONE_PROCESS_ID"));
        int erpPendingCnt   = toInt(prior.get("ERP_PENDING_CNT"));
        int approvalDoneCnt = toInt(prior.get("APPROVAL_DONE_CNT"));
        int rejectCnt       = toInt(prior.get("REJECT_CNT"));
        int confirmedCnt    = toInt(prior.get("CONFIRMED_CNT"));

        // 0) 재시도 초과로 최종 오류가 확정된 건 -> 더 처리하지 않는다
        if (confirmedCnt > 0) {
            LOG.info("[TRANSFER] 최종 오류 확정(ERROR_CONFIRMED) 건 -> 건너뜀 PARTREQ_OID={}", oid);
            return OUT_SKIP;
        }

        // 1) 이미 승인 완료 or 반려 처리된 건 -> 중복 반려
        if (approvalDoneCnt > 0 || rejectCnt > 0) {
            Map<String, Object> ctx = newContext(oid, repository.nextProcessId());
            // 이미 처리된 건의 중복 청구 반려 : 원 처리의 Agent 처리상태(Y 등)를 덮어쓰지 않도록 IF-06 은 호출하지 않는다
            ctx.put(AGENT_STATUS_SKIP, Boolean.TRUE);
            repository.insertMapped(ctx);   // STOCK_PROCESS_FCT FK 부모 행
            String reason = step.message(MSG_TYPE_INTERNAL, MSG_CD_DUPLICATE, DEFAULT_MSG_DUPLICATE);
            step.insertLog(ctx, STEP_INTAKE, STATUS_REJECTED, null, reason, reason);
            String out = step.reject(ctx, reason);
            return OUT_REJECT.equals(out) ? OUT_DUPLICATE : out;
        }

        // 2) ERP 이체가 IN_PROGRESS 로 남음 (이력 갱신 실패 등) -> 이중 이체 위험, 자동처리 보류
        if (erpPendingCnt > 0) {
            LOG.warn("[TRANSFER] ERP 이체 처리중 이력 존재 -> 보류 (수동확인 필요) PARTREQ_OID={}", oid);
            return OUT_HOLD;
        }

        // 3) ERP 이체는 성공, EMS 승인만 미완료 -> 승인 재시도
        if (erpDoneProcessId != null) {
            return resumeApproval(item, oid, erpDoneProcessId);
        }

        // 4) 직전 ERP 이체 / EMS 반려가 ERROR, UNKNOWN(타임아웃) -> 같은 PROCESS_ID 로 그 단계만 재시도
        Map<String, Object> retry = repository.selectRetryTarget(oid, PROCESS_TYPE_NEW_TRANSFER);
        if (retry != null) {
            return retryStep(item, oid, retry);
        }

        // 5) 신규 처리 (이력 없음 or ERP 이체 전 단계에서 실패했던 건)
        return processNew(item, oid, fieldMaps, execType, prior);
    }

    /** 기반려 건 여부 : EMS 가 TRANS_REJT_REASON 을 채워서 보낸 청구 */
    private boolean isPreRejected(Map<String, Object> item) {
        return !isBlank(str(item.get(TRANS_REJT_REASON)));
    }

    /** 신규이체 처리 : INTAKE -> STOCK_CHECK -> ERP_MAPPING -> ERP_TRANSFER -> GEMS_APPROVAL */
    private String processNew(Map<String, Object> item, final String oid, List<Map<String, Object>> fieldMaps,
                              String execType, Map<String, Object> prior) {
        // 기반려 건(EMS가 TRANS_REJT_REASON 을 채워 보낸 건) : 처리 대상에서 제외. 적재, 이력, EMS 반려 요청 모두 하지 않는다
        if (isPreRejected(item)) {
            LOG.info("[TRANSFER] 기반려 청구 -> 처리 대상 제외(SKIP) PARTREQ_OID={}, 사유={}", oid,
                    str(item.get(TRANS_REJT_REASON)));
            return OUT_SKIP;
        }
        // 챗봇 수신으로 PENDING 저장된 건 : 수신 때 만든 PROCESS_ID, STOCK_MAPPED_FCT 헤더, INTAKE 이력 행을 이어서 쓴다
        String pendingProcessId = toInt(prior.get("PENDING_CNT")) > 0 ? str(prior.get("PENDING_PROCESS_ID")) : null;
        Long pendingLogId = (pendingProcessId != null && prior.get("PENDING_LOG_ID") instanceof Number)
                ? Long.valueOf(((Number) prior.get("PENDING_LOG_ID")).longValue()) : null;
        Map<String, Object> ctx = newContext(oid, isBlank(pendingProcessId) ? repository.nextProcessId() : pendingProcessId);

        /* ---------- INTAKE : STOCK_NEW_FCT 적재 + STOCK_MAPPED_FCT 헤더 생성 ---------- */
        // FK 때문에 STOCK_NEW_FCT -> STOCK_MAPPED_FCT(헤더) 를 먼저 만들어야 STOCK_PROCESS_FCT 이력을 남길 수 있다.
        Map<String, Object> newRow;
        try {
            newRow = normalizeNew(item);
            newRow.put(EXEC_TYPE_CD, execType);   // BATCH / MANUAL (최초 적재 값 유지)
            repository.mergeNew(newRow);
            if (isBlank(pendingProcessId)) {
                repository.insertMapped(ctx);
            }
        } catch (RuntimeException e) {
            // 다음 실행 때 신규로 재처리된다 (INTAKE ERROR 는 중복/보류 판단에 쓰이지 않음)
            LOG.error("[TRANSFER] INTAKE 실패 PARTREQ_OID={}", oid, e);
            step.recordIntakeError(ctx, e);
            return OUT_ERROR;
        }
        Long logId;
        if (pendingLogId != null) {
            logId = pendingLogId;
            step.updateLog(ctx, logId, STATUS_IN_PROGRESS, null, null, null);   // PENDING -> IN_PROGRESS
        } else {
            logId = step.insertLog(ctx, STEP_INTAKE, STATUS_IN_PROGRESS, null, null, null);
        }

        step.updateLog(ctx, logId, STATUS_SUCCESS, null, null, null);

        /* ---------- STOCK_CHECK : 가용재고 확인 ---------- */
        logId = step.insertLog(ctx, STEP_STOCK_CHECK, STATUS_IN_PROGRESS, null, null, null);

        BigDecimal totalStock = toDecimal(newRow.get(CURBAL));
        BigDecimal lineStock  = toDecimal(newRow.get(LINE_INV));
        BigDecimal reqQty     = toDecimal(newRow.get(TRANS_QTY));
        BigDecimal availQty   = totalStock.subtract(lineStock);
        String stockMsg = "총재고=" + plain(totalStock) + ", 라인재고=" + plain(lineStock)
                + ", 가용재고=" + plain(availQty) + ", 요청수량=" + plain(reqQty);

        if (reqQty.signum() <= 0) {
            return rejectAtStep(ctx, logId, stockMsg, MSG_CD_INVALID_QTY, DEFAULT_MSG_INVALID_QTY);
        }
        if (availQty.signum() <= 0) {
            return rejectAtStep(ctx, logId, stockMsg, MSG_CD_STOCK_CHECK, DEFAULT_MSG_STOCK_CHECK);
        }
        // 전량 이체만 처리한다. 가용재고가 요청수량보다 적으면 부분이체 없이 반려한다.
        if (availQty.compareTo(reqQty) < 0) {
            return rejectAtStep(ctx, logId, stockMsg, MSG_CD_STOCK_CHECK, DEFAULT_MSG_STOCK_CHECK);
        }
        step.updateLog(ctx, logId, STATUS_SUCCESS, null, stockMsg, null);

        /* ---------- ERP_MAPPING : ERP 변환 및 FCT 적재 ---------- */
        logId = step.insertLog(ctx, STEP_ERP_MAPPING, STATUS_IN_PROGRESS, null, null, null);
        Map<String, Object> mapped;
        try {
            mapped = buildErpMapped(ctx, newRow, availQty, fieldMaps);
            repository.updateMapped(mapped);
        } catch (RuntimeException e) {
            // ERP 변환 오류(코드/필드 매핑 마스터 누락 등) : 이체 요청을 보낼 수 없으므로 반려 (IF-03)
            LOG.error("[TRANSFER] ERP 변환 실패 -> 반려 PARTREQ_OID={}", oid, e);
            return rejectAtStep(ctx, logId, e.getMessage(), MSG_CD_ERP_MAPPING, DEFAULT_MSG_ERP_MAPPING);
        }
        step.updateLog(ctx, logId, STATUS_SUCCESS, null, null, null);

        /* ---------- ERP_TRANSFER : [IF-7] ERP 이체정보 전달 ---------- */
        final Map<String, Object> erpRequest = toErpRequest(mapped);
        Map<String, Object> erpResult = step.runExternalStep(ctx, STEP_ERP_TRANSFER,
                new TransferStepSupport.IfCall() {
                    public Map<String, Object> call() {
                        return ifClient.sendTransferToErp(erpRequest);
                    }
                });
        if (!STATUS_SUCCESS.equals(erpResult.get(STATUS_CD))) {
            // [IF-3] ERP 가 실패로 응답했으면 응답코드의 EXTERNAL 문구(없으면 응답 메시지)로 반려
            //        연결 실패 : ERROR (다음 실행 때 재처리), 응답 타임아웃 : UNKNOWN (수동확인 전까지 보류)
            return step.rejectOnStepFailure(ctx, erpResult, MSG_CD_ERP_FAIL, DEFAULT_MSG_ERP_FAIL);
        }

        /* ---------- GEMS_APPROVAL : [IF-2] EMS To Bin 변경 및 이체승인 ---------- */
        return approve(ctx, newRow, reqQty, OUT_FULL);
    }

    /** STOCK_CHECK 단계 반려 : 이력을 REJECTED 로 갱신하고 EMS 반려 요청 */
    private String rejectAtStep(Map<String, Object> ctx, Long logId, String stockMsg,
                                String msgCd, String defaultMsg) {
        String reason = step.message(MSG_TYPE_INTERNAL, msgCd, defaultMsg);
        step.updateLog(ctx, logId, STATUS_REJECTED, null, stockMsg, reason);
        return step.reject(ctx, reason);
    }

    /**
     * 실패(ERROR / UNKNOWN)했던 ERP_TRANSFER, GEMS_REJECT 재시도 (다음 배치 때 1회씩).
     * 같은 PROCESS_ID 로 이력을 이어 남기고, 실패 횟수가 최대 재시도 횟수를 넘으면
     * TransferStepSupport.runExternalStep 에서 ERROR_CONFIRMED 로 확정한다.
     */
    private String retryStep(Map<String, Object> item, String oid, Map<String, Object> retry) {
        String processId = str(retry.get(PROCESS_ID));
        String stepCd    = str(retry.get(STEP_CD));
        Map<String, Object> ctx = newContext(oid, processId);
        LOG.info("[TRANSFER] {} 재시도 PARTREQ_OID={}, PROCESS_ID={}", stepCd, oid, processId);

        if (STEP_GEMS_REJECT.equals(stepCd)) {
            // 처음 보내려던 반려사유 그대로
            String reason = str(retry.get(AGENT_REJT_REASON));
            if (isBlank(reason)) {
                reason = step.message(MSG_TYPE_EXTERNAL, MSG_CD_ERP_FAIL, DEFAULT_MSG_ERP_FAIL);
            }
            String out = step.reject(ctx, reason);
            return OUT_REJECT.equals(out) ? OUT_RESUME : out;
        }

        // ERP_TRANSFER : 저장해 둔 변환 데이터(STOCK_MAPPED_FCT)로 다시 전달
        Map<String, Object> mapped = repository.selectMappedByProcessId(processId);
        if (mapped == null) {
            LOG.error("[TRANSFER] ERP 이체 재시도 불가 - 변환 데이터 없음 PROCESS_ID={}", processId);
            step.insertErrorLog(ctx, STEP_ERP_TRANSFER, STATUS_ERROR_CONFIRMED, ERR_DATA_NOT_FOUND, "STOCK_MAPPED_FCT 데이터 없음");
            return OUT_CONFIRMED;
        }
        final Map<String, Object> erpRequest = toErpRequest(mapped);
        Map<String, Object> erpResult = step.runExternalStep(ctx, STEP_ERP_TRANSFER,
                new TransferStepSupport.IfCall() {
                    public Map<String, Object> call() {
                        return ifClient.sendTransferToErp(erpRequest);
                    }
                });
        if (!STATUS_SUCCESS.equals(erpResult.get(STATUS_CD))) {
            return step.rejectOnStepFailure(ctx, erpResult, MSG_CD_ERP_FAIL, DEFAULT_MSG_ERP_FAIL);
        }
        return approve(ctx, normalizeNew(item), toDecimal(mapped.get(PI_MENGE)), OUT_RESUME);
    }

    /** ERP 이체는 끝났는데 EMS 승인이 실패했던 건 : 같은 PROCESS_ID 로 승인만 재시도 */
    private String resumeApproval(Map<String, Object> item, String oid, String processId) {
        Map<String, Object> ctx = newContext(oid, processId);
        Map<String, Object> mapped = repository.selectMappedByProcessId(processId);
        if (mapped == null) {
            LOG.error("[TRANSFER] 승인 재시도 불가 - 변환 데이터 없음 PROCESS_ID={}", processId);
            step.insertErrorLog(ctx, STEP_GEMS_APPROVAL, STATUS_ERROR, ERR_DATA_NOT_FOUND, "STOCK_MAPPED_FCT 데이터 없음");
            return OUT_ERROR;
        }
        LOG.info("[TRANSFER] EMS 승인 재시도 PARTREQ_OID={}, PROCESS_ID={}", oid, processId);
        // 수량은 ERP 에 실제로 보낸 값(PI_MENGE)
        return approve(ctx, normalizeNew(item), toDecimal(mapped.get(PI_MENGE)), OUT_RESUME);
    }

    /**
     * GEMS_APPROVAL : [IF-2] To Bin 변경 및 이체승인.
     * To Bin 은 세 번째 자리 값을 8 로 바꿔서 보낸다 (TB-01-1-55 -> TB-01-8-55).
     * 승인 실패는 반려하지 않는다 (ERP 이체가 이미 끝났으므로) -> 다음 실행 때 승인만 재시도.
     */
    private String approve(Map<String, Object> ctx, Map<String, Object> newRow, BigDecimal qty,
                           String successOutcome) {
        String approvalBin;
        try {
            approvalBin = TransferStepSupport.toApprovalBin(str(newRow.get(TO_BIN)));
        } catch (IllegalArgumentException e) {
            step.insertErrorLog(ctx, STEP_GEMS_APPROVAL, STATUS_ERROR, ERR_BIN_CONVERT_FAIL, e.getMessage());
            return OUT_ERROR;
        }
        final Map<String, Object> req = TransferStepSupport.buildBinRequest(newRow, qty, approvalBin);
        Map<String, Object> res = step.runExternalStep(ctx, STEP_GEMS_APPROVAL,
                new TransferStepSupport.IfCall() {
                    public Map<String, Object> call() {
                        return ifClient.approveTransfer(req);
                    }
                });
        return TransferStepSupport.outcome(res, successOutcome);
    }

    private Map<String, Object> newContext(String oid, String processId) {
        return step.newContext(oid, processId, PROCESS_TYPE_NEW_TRANSFER, null);
    }

    /* =====================================================================
     * ERP 변환
     * ===================================================================== */

    /**
     * STOCK_FIELD_MAP_MST(ERP 필드 <- EMS 필드, 1:1 매핑 필드) 로 1차 매핑한 뒤
     * STOCK_CODE_MAP_MST 코드로 매핑하는 4개 필드(PI_FWER, PI_FLGO, PI_TWER, PI_TLGO)를 채운다.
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
        //    From : LOCATION(창고) + REQUEST_SITEID(사업장) 행 -> PI_FWER = ERP_PLANT, PI_FLGO = ERP_SL
        //    To   : TO_LOCATION(창고) + TO_SITEID(사업장) 행   -> PI_TWER = ERP_PLANT, PI_TLGO = ERP_SL
        Map<String, Object> fromCode = findCodeMap(newRow, LOCATION, REQUEST_SITEID);
        Map<String, Object> toCode   = findCodeMap(newRow, TO_LOCATION, TO_SITEID);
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
        checkErpRequired(mapped);
        return mapped;
    }

    /** ERP 전송 전 필수값 확인 (후속처리 역이체에서도 사용) */
    static void checkErpRequired(Map<String, Object> mapped) {
        for (String k : ERP_REQUIRED_FIELDS) {
            if (isBlank(str(mapped.get(k)))) {
                throw new IllegalStateException("ERP 필수값 누락: " + k);
            }
        }
    }

    /** 창고 코드 + 사업장 코드가 모두 일치하는 STOCK_CODE_MAP_MST 행의 ERP_PLANT, ERP_SL (없거나 여러 개면 예외) */
    private Map<String, Object> findCodeMap(Map<String, Object> newRow, String locationField, String siteidField) {
        String location = str(newRow.get(locationField));
        String siteid   = str(newRow.get(siteidField));
        if (isBlank(location) || isBlank(siteid)) {
            throw new IllegalStateException("코드 매핑 키 누락: " + locationField + "=" + location
                    + ", " + siteidField + "=" + siteid);
        }
        return pickCodeMap(repository.selectCodeMap(location, siteid),
                locationField + "/" + siteidField, location + "/" + siteid);
    }

    /** 코드 매핑 조회 결과가 정확히 1건인지 확인 (없거나 ERP 코드가 여러 개면 ERP_MAPPING ERROR) */
    static Map<String, Object> pickCodeMap(List<Map<String, Object>> rows, String keyName, String keyValue) {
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

    /** 7번 IF 요청 : ERP_REQUEST_FIELDS 만 보낸다 (후속처리 역이체에서도 사용) */
    static Map<String, Object> toErpRequest(Map<String, Object> mapped) {
        Map<String, Object> req = new LinkedHashMap<String, Object>();
        for (String k : ERP_REQUEST_FIELDS) {
            req.put(k, mapped.get(k));
        }
        return req;
    }

    /* =====================================================================
     * util
     * ===================================================================== */

    /**
     * STOCK_NEW_FCT 적재용으로 정규화.
     * Number 컬럼은 BigDecimal, 일시 컬럼은 Timestamp 로 바꾸고(null 은 null 유지), 처리유형 코드는 NEW_TRANSFER 로 고정한다.
     */
    private static Map<String, Object> normalizeNew(Map<String, Object> item) {
        Map<String, Object> newRow = new HashMap<String, Object>(item);
        for (String k : NEW_NUMBER_FIELDS) {
            newRow.put(k, toDecimalOrNull(item.get(k)));
        }
        convertDateTimes(newRow, NEW_DATETIME_FIELDS);
        newRow.put(PROCESS_TYPE_CD, PROCESS_TYPE_NEW_TRANSFER);
        return newRow;
    }
}
