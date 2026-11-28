package smartsuite.app.bp.pur.transfer;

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
     * 1. STOCK_RAW_FCT 재고이체 원본 테이블 (= 1번 IF 응답 필드명)
     * ===================================================================== */
    public static final String PARTREQ_OID         = "PARTREQ_OID";         // EMS 식별키
    public static final String FROM_PLANT          = "FROM_PLANT";          // 창고
    public static final String MATERIAL_CD         = "MATERIAL_CD";         // 자재코드
    public static final String MATERIAL_NM         = "MATERIAL_NM";         // 품명
    public static final String MATERIAL_SPEC       = "MATERIAL_SPEC";       // 규격
    public static final String TOTAL_STOCK_QTY     = "TOTAL_STOCK_QTY";     // 총 재고 (Number)
    public static final String REQ_DIV_STOCK_QTY   = "REQ_DIV_STOCK_QTY";   // 현 재고 (Number)
    public static final String LINE_STOCK_QTY      = "LINE_STOCK_QTY";      // 라인 재고 (Number)
    public static final String FROM_BIN            = "FROM_BIN";            // BINNUM
    public static final String FROM_SHELF_CD       = "FROM_SHELF_CD";       // 선반코드
    public static final String UNIT_PRICE          = "UNIT_PRICE";          // 단가 (Number)
    public static final String GEMS_STATUS         = "GEMS_STATUS";         // 이체상태
    public static final String TRANSFER_REQ_AT     = "TRANSFER_REQ_AT";     // 이체요청시간
    public static final String TO_SL               = "TO_SL";               // To 사업장
    public static final String TO_LINE             = "TO_LINE";             // 이체라인
    public static final String TO_PROCESS          = "TO_PROCESS";          // 이체공정
    public static final String TO_PLANT            = "TO_PLANT";            // 이체창고
    public static final String TRANSFER_REQ_QTY    = "TRANSFER_REQ_QTY";    // 요청수량 (Number)
    public static final String TO_BIN              = "TO_BIN";              // To Bin
    public static final String TO_BASKET           = "TO_BASKET";           // To Basket
    public static final String TRANSFER_UNIT_PRICE = "TRANSFER_UNIT_PRICE"; // 이체단가 (Number)
    public static final String LAST_RECEIPT_YMD    = "LAST_RECEIPT_YMD";    // 최종입고일
    public static final String REQ_NO              = "REQ_NO";              // 청구번호
    public static final String WO_NO               = "WO_NO";               // WO 번호
    public static final String TRANSFER_REQ_NM     = "TRANSFER_REQ_NM";     // 이체요청자
    public static final String GEMS_REJECT_REASON  = "GEMS_REJECT_REASON";  // 반려사유
    public static final String TRANSFER_COMP_AT    = "TRANSFER_COMP_AT";    // 이체완료시간
    public static final String DELIVERY_QTY        = "DELIVERY_QTY";        // 택배수량 (Number)
    public static final String RETURN_QTY          = "RETURN_QTY";          // 반품수량 (Number)

    /** 원본 테이블의 Number 타입 컬럼 */
    public static final List<String> RAW_NUMBER_FIELDS = Collections.unmodifiableList(Arrays.asList(
            TOTAL_STOCK_QTY, REQ_DIV_STOCK_QTY, LINE_STOCK_QTY, UNIT_PRICE,
            TRANSFER_REQ_QTY, TRANSFER_UNIT_PRICE, DELIVERY_QTY, RETURN_QTY));

    /* ===== Agent 계산 필드 (테이블 컬럼 아님, 필드 매핑의 원천값으로 사용 가능) ===== */
    public static final String AVAIL_STOCK_QTY = "AVAIL_STOCK_QTY"; // 가용재고 = 총재고 - 라인재고
    public static final String TRANSFER_QTY    = "TRANSFER_QTY";    // 확정 이체수량
    public static final String TRANSFER_TYPE   = "TRANSFER_TYPE";   // FULL / PART

    public static final String TRANSFER_TYPE_FULL = "FULL"; // 전량이체
    public static final String TRANSFER_TYPE_PART = "PART"; // 부분이체

    /* =====================================================================
     * 2. STOCK_MAPPED_FCT 재고이체 변환 테이블 (= 6번 IF ERP 요청 필드)
     * ===================================================================== */
    public static final String PROCESS_ID        = "PROCESS_ID";        // 처리 ID
    public static final String PI_FWER           = "PI_FWER";           // From Plant
    public static final String PI_FLGO           = "PI_FLGO";           // From Storage Location
    public static final String PI_TWER           = "PI_TWER";           // To Plant
    public static final String PL_TLGO           = "PL_TLGO";           // To Storage Location
    public static final String PI_MANTR          = "PI_MANTR";          // Material Number
    public static final String PI_MENGE          = "PI_MENGE";          // Purchase Order Quantity
    public static final String PI_BWTAR          = "PI_BWTAR";          // Valuation Type
    public static final String PI_EKGRP          = "PI_EKGRP";          // Purchase Group
    public static final String PI_EKORG          = "PI_EKORG";          // Purchasing Organization
    public static final String PI_ZZPURCHASER_ID = "PI_ZZPURCHASER_ID"; // Purchaser

    /** 6번 IF 로 ERP 에 보내는 필드 */
    public static final List<String> ERP_REQUEST_FIELDS = Collections.unmodifiableList(Arrays.asList(
            PI_FWER, PI_FLGO, PI_TWER, PL_TLGO, PI_MANTR, PI_MENGE,
            PI_BWTAR, PI_EKGRP, PI_EKORG, PI_ZZPURCHASER_ID));

    /** ERP 전송 전 필수값 */
    public static final List<String> ERP_REQUIRED_FIELDS = Collections.unmodifiableList(Arrays.asList(
            PI_FWER, PI_FLGO, PI_TWER, PL_TLGO, PI_MANTR, PI_MENGE));

    /* =====================================================================
     * 3. STOCK_PROCESS_FCT 재고이체 상태 이력 테이블
     * ===================================================================== */
    public static final String LOG_ID              = "LOG_ID";
    public static final String PROCESS_TYPE_CD     = "PROCESS_TYPE_CD";
    public static final String STEP_CD             = "STEP_CD";
    public static final String STATUS_CD           = "STATUS_CD";
    public static final String PE_EXPPURCHASEORDER = "PE_EXPPURCHASEORDER"; // ERP PO 번호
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
    public static final String MSG_TYPE_CD   = "MSG_TYPE_CD";    // STOCK_MSG_MAP_MST
    public static final String MSG_CD        = "MSG_CD";
    public static final String MSG_TEXT      = "MSG_TEXT";

    /* ----- STOCK_MSG_MAP_MST 반려 메시지 (마스터에 없으면 기본 문구 사용) ----- */
    public static final String MSG_TYPE_REJECT    = "REJECT";
    public static final String MSG_CD_DUPLICATE   = "DUPLICATE";
    public static final String MSG_CD_NO_STOCK    = "NO_STOCK";
    public static final String MSG_CD_INVALID_QTY = "INVALID_QTY";

    public static final String DEFAULT_MSG_DUPLICATE   = "중복 이체 청구";
    public static final String DEFAULT_MSG_NO_STOCK    = "가용재고 없음";
    public static final String DEFAULT_MSG_INVALID_QTY = "요청수량 오류";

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
