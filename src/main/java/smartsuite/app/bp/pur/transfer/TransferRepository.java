package smartsuite.app.bp.pur.transfer;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.apache.ibatis.session.SqlSession;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Repository;

/**
 * 재고이체 테이블 접근 (MyBatis, Map 기반).
 *
 * STOCK_RAW_FCT / STOCK_MAPPED_FCT / STOCK_PROCESS_FCT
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

    /* ---------------- 공통 ---------------- */

    /** 처리 ID 채번 */
    public String nextProcessId() {
        return sqlSession.selectOne(NS + "selectNextProcessId");
    }

    /* ---------------- STOCK_RAW_FCT ---------------- */

    /** 원본 적재 (기존 건이면 갱신) */
    public int mergeRaw(Map<String, Object> raw) {
        return sqlSession.update(NS + "mergeStockRaw", raw);
    }

    /* ---------------- STOCK_MAPPED_FCT ---------------- */

    public int insertMapped(Map<String, Object> mapped) {
        return sqlSession.insert(NS + "insertStockMapped", mapped);
    }

    public Map<String, Object> selectMappedByProcessId(String processId) {
        Map<String, Object> param = new HashMap<String, Object>();
        param.put(TransferConst.PROCESS_ID, processId);
        return sqlSession.selectOne(NS + "selectStockMappedByProcessId", param);
    }

    /* ---------------- STOCK_PROCESS_FCT ---------------- */

    /** 상태 이력 등록. 채번된 LOG_ID 를 반환한다. */
    public Long insertProcessLog(Map<String, Object> log) {
        sqlSession.insert(NS + "insertStockProcess", log);
        Object id = log.get(TransferConst.LOG_ID);
        return id == null ? null : Long.valueOf(id.toString());
    }

    /** 상태 이력 결과 갱신 (LOG_ID 기준) */
    public int updateProcessLog(Map<String, Object> log) {
        return sqlSession.update(NS + "updateStockProcess", log);
    }

    /**
     * 신규이체 기처리 상태 요약 (중복 / 재처리 판단용).
     * ERP_DONE_PROCESS_ID, ERP_PENDING_CNT, APPROVAL_DONE_CNT, REJECT_CNT
     */
    public Map<String, Object> selectPriorState(String partreqOid) {
        Map<String, Object> param = new HashMap<String, Object>();
        param.put(TransferConst.PARTREQ_OID, partreqOid);
        param.put(TransferConst.PROCESS_TYPE_CD, TransferConst.PROCESS_TYPE_NEW_TRANSFER);
        Map<String, Object> res = sqlSession.selectOne(NS + "selectPriorState", param);
        return res == null ? new HashMap<String, Object>() : res;
    }

    /* ---------------- [TEMP] 1번 IF 연동 전 테스트용 ---------------- */

    /**
     * [TEMP] EMS 청구목록 대신 STOCK_RAW_FCT_EMS 테이블 조회.
     * 1번 IF 응답과 같은 형태(STOCK_RAW_FCT 컬럼명 키의 Map 목록)로 반환한다.
     * EMS 연동 완료 후 삭제.
     */
    public List<Map<String, Object>> selectTestEmsRequestList() {
        return sqlSession.selectList(NS + "selectTestEmsRequestList");
    }

    /* ---------------- 매핑 마스터 ---------------- */

    /** STOCK_FIELD_MAP_MST 전체 */
    public List<Map<String, Object>> selectFieldMapList() {
        return sqlSession.selectList(NS + "selectFieldMapList");
    }

    /** STOCK_CODE_MAP_MST : EMS From 창고 + EMS To 사업장 -> ERP 창고/사업장 */
    public Map<String, Object> selectCodeMap(String gemsFromPlantCd, String gemsToSlCd) {
        Map<String, Object> param = new HashMap<String, Object>();
        param.put("GEMS_FROM_PLANT_CD", gemsFromPlantCd);
        param.put("GEMS_TO_SL_CD", gemsToSlCd);
        return sqlSession.selectOne(NS + "selectCodeMap", param);
    }

    /** STOCK_MSG_MAP_MST 메시지 문구 */
    public String selectMessage(String msgTypeCd, String msgCd) {
        Map<String, Object> param = new HashMap<String, Object>();
        param.put(TransferConst.MSG_TYPE_CD, msgTypeCd);
        param.put(TransferConst.MSG_CD, msgCd);
        return sqlSession.selectOne(NS + "selectMessage", param);
    }
}
