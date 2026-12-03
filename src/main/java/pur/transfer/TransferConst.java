package pur.transfer;

import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * 재고 이체 Agent 공통 상수.
 * DTO 를 쓰지 않으므로 Map 키(= 테이블 컬럼명)와 코드값을 모두 여기서 관리한다.
 */
public final class TransferConst {

    private TransferConst() {
    }

    /* =====================================================================
     * 1. STOCK_NEW_FCT 재고이체 신규 팩트 테이블 (= 1번 IF 응답 필드명)
     * ===================================================================== */
    public static final String PARTREQ_OID         = "PARTREQ_OID";         // EMS 식별키
    public static final String SN_TYPE             = "SN_TYPE";             // S/N TYPE
    public static final String LOCATION            = "LOCATION";            // 창고
    public static final String ITEMNUM             = "ITEMNUM";             // 자재코드
    public static final String DESCRIPTION         = "DESCRIPTION";         // 품명
    public static final String STANDARD            = "STANDARD";            // 규격
    public static final String CURBAL              = "CURBAL";              // 총 재고 (Number)
    public static final String REQUEST_CURBAL      = "REQUEST_CURBAL";      // 현 재고 (Number)
    public static final String LINE_INV            = "LINE_INV";            // 라인 재고 (Number)
    public static final String BINNUM              = "BINNUM";              // BINNUM
    public static final String BASKET              = "BASKET";              // 선반코드
    public static final String LASTCODE            = "LASTCODE";            // 단가 (Number)
    public static final String STATUS_NM           = "STATUS_NM";           // 이체상태
    public static final String TRANS_REQ_DT        = "TRANS_REQ_DT";        // 이체요청시간
    public static final String TO_SITEID           = "TO_SITEID";           // To 사업장 코드
    public static final String TO_SITEID_NM        = "TO_SITEID_NM";        // To 사업장
    public static final String TRANS_LINE          = "TRANS_LINE";          // 이체라인
    public static final String TRANS_AREA          = "TRANS_AREA";          // 이체공정
    public static final String TO_LOCATION_NM      = "TO_LOCATION_NM";      // 이체창고
    public static final String TRANS_QTY           = "TRANS_QTY";           // 요청수량 (Number)
    public static final String TO_BIN              = "TO_BIN";              // To Bin
    public static final String TO_BASKET           = "TO_BASKET";           // To Basket
    public static final String TRANS_COST          = "TRANS_COST";          // 이체단가 (Number)
    public static final String MAXREC_DT           = "MAXREC_DT";           // 최종입고일
    public static final String REQNUM              = "REQNUM";              // 청구번호
    public static final String WONO                = "WONO";                // WO 번호
    public static final String TRANS_REQBY_NM      = "TRANS_REQBY_NM";      // 이체요청자
    public static final String TRANS_REJT_REASON   = "TRANS_REJT_REASON";   // 반려사유
    public static final String TRANS_DT            = "TRANS_DT";            // 이체완료시간

    /** STOCK_NEW_FCT 의 Number 타입 컬럼 */
    public static final List<String> NEW_NUMBER_FIELDS = Collections.unmodifiableList(Arrays.asList(
            CURBAL, REQUEST_CURBAL, LINE_INV, LASTCODE, TRANS_QTY, TRANS_COST));

    /* =====================================================================
     * 1-2. STOCK_FU_FCT 재고이체 후속 팩트 테이블 (5번 IF 응답 필드명)
     *      PARTREQ_OID, PROCESS_TYPE_CD 는 공통 키 사용
     * ===================================================================== */
    public static final String FOLLOWUP_ID         = "FOLLOWUP_ID";         // 후속처리 식별키
    public static final String DELIVERYYN          = "DELIVERYYN";          // 상태
    public static final String YE_REQQTY           = "YE_REQQTY";           // 청구수량 (Number)
    public static final String YE_DELIVERYQTY      = "YE_DELIVERYQTY";      // 택배수량 (Number)
    public static final String YE_RTNQTY           = "YE_RTNQTY";           // 반납수량 (Number)
    public static final String TRANS_COMP_DT       = "TRANS_COMP_DT";       // 이체완료시간
    public static final String YE_DELIVERY_DT      = "YE_DELIVERY_DT";      // 택배완료시간
    public static final String YE_RTNREJDESC       = "YE_RTNREJDESC";       // 변동사유
    public static final String YE_RTNDESCRIPTION   = "YE_RTNDESCRIPTION";   // 반납사유

    /** STOCK_FU_FCT 의 Number 타입 컬럼 */
    public static final List<String> FU_NUMBER_FIELDS = Collections.unmodifiableList(Arrays.asList(
            YE_REQQTY, YE_DELIVERYQTY, YE_RTNQTY));

    /* ===== Agent 계산 필드 (테이블 컬럼 아님, 필드 매핑의 원천값으로 사용 가능) ===== */
    public static final String AVAIL_STOCK_QTY = "AVAIL_STOCK_QTY"; // 가용재고 = 총재고 - 라인재고

    /* =====================================================================
     * 2. STOCK_MAPPED_FCT 재고이체 변환 테이블 (= 6번 IF ERP 요청 필드)
     * ===================================================================== */
    public static final String PROCESS_ID        = "PROCESS_ID";        // 처리 ID
    public static final String PI_FWER           = "PI_FWER";           // From Plant
    public static final String PI_FLGO           = "PI_FLGO";           // From Storage Location
    public static final String PI_TWER           = "PI_TWER";           // To Plant
    public static final String PI_TLGO           = "PI_TLGO";           // To Storage Location
    public static final String PI_MATNR          = "PI_MATNR";          // Material Number
    public static final String PI_MENGE          = "PI_MENGE";          // Purchase Order Quantity
    public static final String PI_BWTAR          = "PI_BWTAR";          // Valuation Type
    public static final String PI_EKGRP          = "PI_EKGRP";          // Purchase Group
    public static final String PI_EKORG          = "PI_EKORG";          // Purchasing Organization
    public static final String PI_ZZPURCHASER_ID = "PI_ZZPURCHASER_ID"; // Purchaser

    /** 6번 IF 로 ERP 에 보내는 필드 */
    public static final List<String> ERP_REQUEST_FIELDS = Collections.unmodifiableList(Arrays.asList(
            PARTREQ_OID, PI_FWER, PI_FLGO, PI_TWER, PI_TLGO, PI_MATNR, PI_MENGE,
            PI_BWTAR, PI_EKGRP, PI_EKORG, PI_ZZPURCHASER_ID));

    /** ERP 전송 전 필수값 */
    public static final List<String> ERP_REQUIRED_FIELDS = Collections.unmodifiableList(Arrays.asList(
            PI_FWER, PI_FLGO, PI_TWER, PI_TLGO, PI_MATNR, PI_MENGE));

    /* =====================================================================
     * 3. STOCK_PROCESS_FCT 재고이체 상태 이력 테이블
     *    (PROCESS_TYPE_CD 는 STOCK_NEW_FCT, STOCK_FU_FCT 에도 있는 공통 컬럼)
     * ===================================================================== */
    public static final String LOG_ID              = "LOG_ID";
    public static final String PROCESS_TYPE_CD     = "PROCESS_TYPE_CD";
    public static final String STEP_CD             = "STEP_CD";
    public static final String STATUS_CD           = "STATUS_CD";
    public static final String RESULT_CD           = "RESULT_CD";           // 외부 응답코드
    public static final String RESULT_MSG          = "RESULT_MSG";          // 외부 응답메시지
    public static final String GEMS_REQ_REASON     = "GEMS_REQ_REASON";     // EMS 전송 반려사유

    /* ----- PROCESS_TYPE_CD 처리유형 ----- */
    public static final String PROCESS_TYPE_NEW_TRANSFER  = "NEW_TRANSFER";  // 신규이체
    public static final String PROCESS_TYPE_RETURN        = "RETURN";        // 반품
    public static final String PROCESS_TYPE_ZERO_DELIVERY = "ZERO_DELIVERY"; // 택배 0개 수량

    /* ----- STEP_CD 처리단계 ----- */
    public static final String STEP_INTAKE                  = "INTAKE";                  // 원본 FCT 적재
    public static final String STEP_STOCK_MAPPING           = "STOCK_MAPPING";           // 가용재고 확인
    public static final String STEP_ERP_MAPPING             = "ERP_MAPPING";             // ERP 변환 및 FCT 적재
    public static final String STEP_ERP_TRANSFER            = "ERP_TRANSFER";            // ERP 이체, 역이체
    public static final String STEP_GEMS_APPROVAL           = "GEMS_APPROVAL";           // EMS To Bin 변경 및 이체승인
    public static final String STEP_ORIGINAL_TRANSFER_CHECK = "ORIGINAL_TRANSFER_CHECK"; // 후속 건 원이체 존재여부 확인
    public static final String STEP_GEMS_RESTORE            = "GEMS_RESTORE";            // EMS To Bin 원복
    public static final String STEP_GEMS_REJECT             = "GEMS_REJECT";             // EMS 반려

    /* ----- STATUS_CD 처리상태 ----- */
    public static final String STATUS_RECEIVED    = "RECEIVED";    // 접수
    public static final String STATUS_IN_PROGRESS = "IN_PROGRESS"; // 처리중
    public static final String STATUS_SUCCESS     = "SUCCESS";     // 성공
    public static final String STATUS_REJECTED    = "REJECTED";    // 반려
    public static final String STATUS_ERROR       = "ERROR";       // 기술오류
    public static final String STATUS_UNKNOWN     = "UNKNOWN";     // 결과 미확인

    /* =====================================================================
     * 4~6. 매핑 마스터
     * ===================================================================== */
    public static final String ERP_FIELD_NM  = "ERP_FIELD_NM";   // STOCK_FIELD_MAP_MST
    public static final String GEMS_FIELD_NM = "GEMS_FIELD_NM";
    public static final String ERP_PLANT     = "ERP_PLANT";      // STOCK_CODE_MAP_MST
    public static final String ERP_SL        = "ERP_SL";
    public static final String GEMS_LOCATION      = "GEMS_LOCATION";      // STOCK_CODE_MAP_MST 조회 키 (EMS From 창고)
    public static final String GEMS_TO_SITEID      = "GEMS_TO_SITEID";      // STOCK_CODE_MAP_MST 조회 키 (EMS To 사업장)
    public static final String MSG_TYPE_CD   = "MSG_TYPE_CD";    // STOCK_MSG_MAP_MST
    public static final String MSG_CD        = "MSG_CD";
    public static final String MSG_TEXT      = "MSG_TEXT";

    /* ----- STOCK_MSG_MAP_MST 반려 메시지 (마스터에 없으면 기본 문구 사용) ----- */
    public static final String MSG_TYPE_REJECT    = "REJECT";
    public static final String MSG_CD_DUPLICATE   = "DUPLICATE";
    public static final String MSG_CD_NO_STOCK    = "NO_STOCK";
    public static final String MSG_CD_INVALID_QTY = "INVALID_QTY";
    public static final String MSG_CD_SHORT_STOCK = "SHORT_STOCK";

    public static final String DEFAULT_MSG_DUPLICATE   = "중복 이체 청구";
    public static final String DEFAULT_MSG_NO_STOCK    = "가용재고 없음";
    public static final String DEFAULT_MSG_INVALID_QTY = "요청수량 오류";
    public static final String DEFAULT_MSG_SHORT_STOCK = "가용재고 부족 (부분이체 불가)";

    /* =====================================================================
     * 외부 IF 요청/응답 키
     * ===================================================================== */
    public static final String REJECT_REASON = "REJECT_REASON"; // 3번 IF 요청 : 반려사유

    /**
     * 외부 응답의 RESULT_CD 가 이 값 중 하나이면 성공.
     * RESULT_CD 가 없으면 HTTP 2xx 만으로 성공 처리한다.
     */
    public static final Set<String> SUCCESS_RESULT_CODES = Collections.unmodifiableSet(
            new HashSet<String>(Arrays.asList("S", "SUCCESS", "0000", "200")));
}
