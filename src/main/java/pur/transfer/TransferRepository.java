package pur.transfer;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.apache.ibatis.session.SqlSession;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Repository;

/**
 * 재고이체 테이블 접근 (MyBatis, Map 기반).
 *
 * STOCK_NEW_FCT / STOCK_FU_FCT / STOCK_MAPPED_FCT / STOCK_PROCESS_FCT
 * STOCK_FIELD_MAP_MST / STOCK_CODE_MAP_MST / STOCK_MSG_MAP_MST
 *
 * 주의 : 상태 이력(IN_PROGRESS 등)이 외부 IF 호출 전에 바로 커밋되어야 하므로
 *        호출 측에서 @Transactional 로 묶지 않는다.
 */
@Repository
public class TransferRepository {

    private static final String NS = "bp.pur.transfer.";

    @Autowired
    private SqlSession sqlSession;

    /* ---------------- 결과 Map 키 대문자 통일 ---------------- */

    /**
     * 조회 결과 Map 의 키를 대문자로 통일한다.
     * 프로젝트 MyBatis 설정에 따라 컬럼 키가 소문자(partreq_oid)로 올 수 있는데,
     * Agent 코드는 TransferConst 의 대문자 키(PARTREQ_OID)로 값을 읽기 때문이다.
     */
    private static Map<String, Object> upperKeys(Map<String, Object> row) {
        if (row == null) {
            return null;
        }
        Map<String, Object> res = new HashMap<String, Object>();
        for (Map.Entry<String, Object> e : row.entrySet()) {
            res.put(e.getKey() == null ? null : e.getKey().toUpperCase(), e.getValue());
        }
        return res;
    }

    private static List<Map<String, Object>> upperKeyList(List<Map<String, Object>> rows) {
        if (rows == null) {
            return null;
        }
        List<Map<String, Object>> res = new java.util.ArrayList<Map<String, Object>>(rows.size());
        for (Map<String, Object> row : rows) {
            res.add(upperKeys(row));
        }
        return res;
    }

    /* ---------------- 공통 ---------------- */

    /** 처리 ID 채번 */
    public String nextProcessId() {
        return sqlSession.selectOne(NS + "selectNextProcessId");
    }

    /* ---------------- STOCK_NEW_FCT ---------------- */

    /** 재고이체 원복 팩트(STOCK_RESTORE_FCT) 저장. FOLLOWUP_ID 당 1건 (다시 저장하면 갱신) */
    public int mergeRestore(Map<String, Object> restoreRow) {
        return sqlSession.update(NS + "mergeStockRestore", restoreRow);
    }

    /* ---------------- 실행 락 (STOCK_AGENT_LOCK) ---------------- */

    /** 락 행이 없으면 생성 (소유자 없는 상태). 동시에 생성하면 한쪽은 유니크 오류가 날 수 있다. */
    public int insertLockIfMissing(String lockNm) {
        Map<String, Object> param = new HashMap<String, Object>();
        param.put("LOCK_NM", lockNm);
        return sqlSession.update(NS + "insertLockIfMissing", param);
    }

    /** 락 선점 시도. 소유자가 없거나 만료된 경우에만 1건 갱신된다 (Oracle 행 잠금으로 원자적). */
    public int acquireLock(Map<String, Object> param) {
        return sqlSession.update(NS + "acquireLock", param);
    }

    /** 락 만료 시각 연장 (내 토큰일 때만). 0건이면 락을 잃은 것 */
    public int renewLock(Map<String, Object> param) {
        return sqlSession.update(NS + "renewLock", param);
    }

    /** 락 해제 (내 토큰일 때만) */
    public int releaseLock(Map<String, Object> param) {
        return sqlSession.update(NS + "releaseLock", param);
    }

    /** 현재 락 상태 (안내 메시지용) */
    public Map<String, Object> selectLock(String lockNm) {
        Map<String, Object> param = new HashMap<String, Object>();
        param.put("LOCK_NM", lockNm);
        return upperKeys(sqlSession.<Map<String, Object>>selectOne(NS + "selectLock", param));
    }

    /**
     * 기접수 여부 : STOCK_NEW_FCT 에 같은 groupKey(REQNUM, WONO, ITEMNUM, TO_SITEID)이면서
     * PARTREQ_OID 가 다른 행의 건수. (같은 PARTREQ_OID 는 재시도/중복 판단이 따로 처리하므로 세지 않는다)
     */
    public int countReceivedByGroupKey(String reqnum, String wono, String itemnum, String toSiteid, String partreqOid) {
        Map<String, Object> param = new HashMap<String, Object>();
        param.put(TransferConst.REQNUM, reqnum);
        param.put(TransferConst.WONO, wono);
        param.put(TransferConst.ITEMNUM, itemnum);
        param.put(TransferConst.TO_SITEID, toSiteid);
        param.put(TransferConst.PARTREQ_OID, partreqOid);
        Integer cnt = sqlSession.selectOne(NS + "countReceivedByGroupKey", param);
        return cnt == null ? 0 : cnt.intValue();
    }

    /** 신규 팩트 적재 (기존 건이면 최신 EMS 값으로 갱신) */
    public int mergeNew(Map<String, Object> newRow) {
        return sqlSession.update(NS + "mergeStockNew", newRow);
    }

    /**
     * 키 컬럼만으로 STOCK_NEW_FCT 부모 행 생성 (PROCESS_TYPE_CD = NEW_TRANSFER). 이미 있으면 그대로 둔다.
     * INTAKE 실패 이력, 원이체가 없는 후속처리 건의 FK 를 만족시키기 위함.
     */
    public int mergeNewKeyOnly(String partreqOid) {
        Map<String, Object> param = new HashMap<String, Object>();
        param.put(TransferConst.PARTREQ_OID, partreqOid);
        param.put(TransferConst.PROCESS_TYPE_CD, TransferConst.PROCESS_TYPE_NEW_TRANSFER);
        return sqlSession.update(NS + "mergeStockNewKeyOnly", param);
    }

    /** 원이체 STOCK_NEW_FCT 행 (IF-04 To Bin 원복 요청 구성용) */
    public Map<String, Object> selectNewByOid(String partreqOid) {
        Map<String, Object> param = new HashMap<String, Object>();
        param.put(TransferConst.PARTREQ_OID, partreqOid);
        return upperKeys(sqlSession.<Map<String, Object>>selectOne(NS + "selectStockNewByOid", param));
    }

    /* ---------------- STOCK_FU_FCT ---------------- */

    /** 후속처리 ID 채번 */
    public String nextFollowupId() {
        return sqlSession.selectOne(NS + "selectNextFollowupId");
    }

    /** 5번 IF 후속처리 대상 적재 */
    public int insertFu(Map<String, Object> fuRow) {
        return sqlSession.insert(NS + "insertStockFu", fuRow);
    }

    /** INTAKE 실패 이력용 : 키 컬럼만으로 STOCK_FU_FCT 행 생성 (이미 있으면 그대로) */
    public int mergeFuKeyOnly(Map<String, Object> ctx) {
        return sqlSession.update(NS + "mergeStockFuKeyOnly", ctx);
    }

    /* ---------------- STOCK_MAPPED_FCT ---------------- */

    /**
     * 처리 헤더 행 생성 (PROCESS_ID, PARTREQ_OID, FOLLOWUP_ID, PROCESS_TYPE_CD).
     * STOCK_PROCESS_FCT 가 PROCESS_ID 를 참조하므로 상태 이력보다 먼저 만들어야 한다.
     */
    public int insertMapped(Map<String, Object> header) {
        return sqlSession.insert(NS + "insertStockMapped", header);
    }

    /** ERP_MAPPING 단계 결과(PI_* 컬럼) 갱신 */
    public int updateMapped(Map<String, Object> mapped) {
        return sqlSession.update(NS + "updateStockMapped", mapped);
    }

    public Map<String, Object> selectMappedByProcessId(String processId) {
        Map<String, Object> param = new HashMap<String, Object>();
        param.put(TransferConst.PROCESS_ID, processId);
        return upperKeys(sqlSession.<Map<String, Object>>selectOne(NS + "selectStockMappedByProcessId", param));
    }

    /* ---------------- STOCK_PROCESS_FCT ---------------- */

    /** 상태 이력 등록. 채번된 LOG_ID 를 반환한다. */
    public Long insertProcessLog(Map<String, Object> log) {
        sqlSession.insert(NS + "insertStockProcess", log);
        Object id = log.get(TransferConst.LOG_ID);
        return id == null ? null : Long.valueOf(id.toString());
    }

    /** LOG_ID 의 STEP_CD (IF-06 처리상태 판단용). 없으면 null */
    public String selectProcessLogStep(Long logId) {
        return sqlSession.selectOne(NS + "selectStockProcessStep", logId);
    }

    /** 상태 이력 결과 갱신 (LOG_ID 기준) */
    public int updateProcessLog(Map<String, Object> log) {
        return sqlSession.update(NS + "updateStockProcess", log);
    }

    /**
     * 처리유형별 기처리 상태 요약 (중복 / 처리중 / 재처리 판단용).
     * ERP_DONE_PROCESS_ID, ERP_PENDING_CNT, APPROVAL_DONE_CNT,
     * RESTORE_DONE_CNT, RESTORE_PENDING_CNT, REJECT_CNT
     */
    public Map<String, Object> selectPriorState(String partreqOid, String processTypeCd) {
        Map<String, Object> param = new HashMap<String, Object>();
        param.put(TransferConst.PARTREQ_OID, partreqOid);
        param.put(TransferConst.PROCESS_TYPE_CD, processTypeCd);
        Map<String, Object> res = upperKeys(sqlSession.<Map<String, Object>>selectOne(NS + "selectPriorState", param));
        return res == null ? new HashMap<String, Object>() : res;
    }

    /**
     * IF 단계 실패 횟수 : 같은 PARTREQ_OID, 처리유형, 단계의 ERROR / UNKNOWN / ERROR_CONFIRMED 이력 건수.
     * 재시도 횟수 판단용 (이번 실패 이력까지 포함).
     */
    public int countStepFailures(Map<String, Object> ctx, String stepCd) {
        Map<String, Object> param = new HashMap<String, Object>();
        param.put(TransferConst.PARTREQ_OID, ctx.get(TransferConst.PARTREQ_OID));
        param.put(TransferConst.PROCESS_TYPE_CD, ctx.get(TransferConst.PROCESS_TYPE_CD));
        param.put(TransferConst.STEP_CD, stepCd);
        Integer cnt = sqlSession.selectOne(NS + "countStepFailures", param);
        return cnt == null ? 0 : cnt.intValue();
    }

    /**
     * 재시도 대상 : 가장 최근에 실패(ERROR / UNKNOWN)한 ERP_TRANSFER 또는 GEMS_REJECT 이력.
     * LOG_ID, PROCESS_ID, FOLLOWUP_ID, STEP_CD, AGENT_REJT_REASON. 없으면 null.
     * (GEMS_APPROVAL / GEMS_RESTORE 재시도는 ERP_DONE_PROCESS_ID 로 판단한다)
     */
    public Map<String, Object> selectRetryTarget(String partreqOid, String processTypeCd) {
        Map<String, Object> param = new HashMap<String, Object>();
        param.put(TransferConst.PARTREQ_OID, partreqOid);
        param.put(TransferConst.PROCESS_TYPE_CD, processTypeCd);
        return upperKeys(sqlSession.<Map<String, Object>>selectOne(NS + "selectRetryTarget", param));
    }

    /**
     * 후속처리 원이체 : 같은 PARTREQ_OID 의 신규이체(NEW_TRANSFER) 중 ERP 이체가 성공한 마지막 처리의
     * STOCK_MAPPED_FCT 행 (ERP 에 실제로 보낸 PI_* 값). 없으면 null.
     */
    public Map<String, Object> selectOriginalTransfer(String partreqOid) {
        Map<String, Object> param = new HashMap<String, Object>();
        param.put(TransferConst.PARTREQ_OID, partreqOid);
        return upperKeys(sqlSession.<Map<String, Object>>selectOne(NS + "selectOriginalTransfer", param));
    }

    /* ---------------- [TEMP] 1번 IF 연동 전 테스트용 ---------------- */

    /**
     * [TEMP] EMS 청구목록 대신 STOCK_NEW_FCT_EMS 테이블 조회.
     * 1번 IF 응답과 같은 형태(STOCK_NEW_FCT 컬럼명 키의 Map 목록)로 반환한다.
     * EMS 연동 완료 후 삭제.
     */
    public List<Map<String, Object>> selectTestEmsRequestList() {
        return upperKeyList(sqlSession.selectList(NS + "selectTestEmsRequestList"));
    }

    /**
     * [TEMP] EMS 후속처리 대상(5번 IF) 대신 STOCK_FU_FCT_EMS 테이블 조회.
     * 5번 IF 응답과 같은 형태(응답 필드명 키의 Map 목록)로 반환한다.
     * EMS 연동 완료 후 삭제.
     */
    public List<Map<String, Object>> selectTestFollowUpList() {
        return upperKeyList(sqlSession.selectList(NS + "selectTestFollowUpList"));
    }

    /* ---------------- 매핑 마스터 ---------------- */

    /** STOCK_FIELD_MAP_MST 전체 */
    public List<Map<String, Object>> selectFieldMapList() {
        return upperKeyList(sqlSession.selectList(NS + "selectFieldMapList"));
    }

    /**
     * STOCK_CODE_MAP_MST : EMS From 창고 코드(GEMS_LOCATION) -> ERP 창고/사업장 (ERP_PLANT, ERP_SL).
     * 중복 제거(DISTINCT)한 목록을 돌려주므로 1건이 아니면 매핑이 없거나 모호한 것이다.
     */
    public List<Map<String, Object>> selectCodeMapByLocation(String gemsLocation) {
        Map<String, Object> param = new HashMap<String, Object>();
        param.put(TransferConst.GEMS_LOCATION, gemsLocation);
        return upperKeyList(sqlSession.selectList(NS + "selectCodeMapByLocation", param));
    }

    /** STOCK_CODE_MAP_MST : EMS From 창고 코드(GEMS_LOCATION) 와 매핑되는 To 사업장 코드(GEMS_TO_SITEID) (STOCK_RESTORE_FCT.TO_SITEID) */
    public List<Map<String, Object>> selectToSiteidByLocation(String gemsLocation) {
        Map<String, Object> param = new HashMap<String, Object>();
        param.put(TransferConst.GEMS_LOCATION, gemsLocation);
        return upperKeyList(sqlSession.selectList(NS + "selectToSiteidByLocation", param));
    }

    /** STOCK_CODE_MAP_MST : EMS To 사업장 코드(GEMS_TO_SITEID) -> ERP 창고/사업장 (ERP_PLANT, ERP_SL) */
    public List<Map<String, Object>> selectCodeMapBySiteid(String gemsToSiteid) {
        Map<String, Object> param = new HashMap<String, Object>();
        param.put(TransferConst.GEMS_TO_SITEID, gemsToSiteid);
        return upperKeyList(sqlSession.selectList(NS + "selectCodeMapBySiteid", param));
    }

    /** STOCK_MSG_MAP_MST 메시지 문구 */
    public String selectMessage(String msgTypeCd, String msgCd) {
        Map<String, Object> param = new HashMap<String, Object>();
        param.put(TransferConst.MSG_TYPE_CD, msgTypeCd);
        param.put(TransferConst.MSG_CD, msgCd);
        return sqlSession.selectOne(NS + "selectMessage", param);
    }
}
