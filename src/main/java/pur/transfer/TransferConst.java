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
    public static final String LOCATION            = "LOCATION";            // From 창고 코드
    public static final String LOCATION_NM         = "LOCATION_NM";         // From 창고 명
    public static final String REQUEST_SITEID      = "REQUEST_SITEID";      // From 사업장 코드
    public static final String REQUEST_SITEID_NM   = "REQUEST_SITEID_NM";   // From 사업장 명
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
    public static final String TO_LOCATION         = "TO_LOCATION";         // To 창고 코드
    public static final String TO_LOCATION_NM      = "TO_LOCATION_NM";      // To 창고 명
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

    /** STOCK_NEW_FCT 의 EMS 일시 컬럼 (DATE) */
    public static final List<String> NEW_DATETIME_FIELDS = Collections.unmodifiableList(Arrays.asList(
            TRANS_REQ_DT, TRANS_DT, MAXREC_DT));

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
    public static final String EXCESSIVE_ASK_REASON = "EXCESSIVE_ASK_REASON"; // 상세사유

    /** STOCK_FU_FCT 의 Number 타입 컬럼 */
    public static final List<String> FU_NUMBER_FIELDS = Collections.unmodifiableList(Arrays.asList(
            YE_REQQTY, YE_DELIVERYQTY, YE_RTNQTY));

    /** STOCK_FU_FCT 의 EMS 일시 컬럼 (DATE) */
    public static final List<String> FU_DATETIME_FIELDS = Collections.unmodifiableList(Arrays.asList(
            TRANS_COMP_DT, YE_DELIVERY_DT));

    /* ===== Agent 계산 필드 (테이블 컬럼 아님, 필드 매핑의 원천값으로 사용 가능) ===== */
    public static final String AVAIL_STOCK_QTY = "AVAIL_STOCK_QTY"; // 가용재고 = 총재고 - 라인재고

    /* =====================================================================
     * 2. STOCK_MAPPED_FCT 재고이체 변환 테이블 (= 7번 IF ERP 요청 필드)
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

    /** 7번 IF 로 ERP 에 보내는 필드 */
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
    public static final String AGENT_REJT_REASON   = "AGENT_REJT_REASON";   // Agent 작성 반려사유 (REJECTED 이력에 저장)
    public static final String AGENT_ERR_CD        = "AGENT_ERR_CD";        // Agent 분류 오류 코드 (ERROR / UNKNOWN 이력에 저장)

    /* ----- AGENT_ERR_CD 오류 코드 (STOCK_MSG_MAP_MST MSG_TYPE_CD = 'ERROR_CD' 에 설명 등록) ----- */
    public static final String ERR_IF_CONN_FAIL     = "IF_CONN_FAIL";      // IF 연결 실패 (상대 서버에 연결하지 못함)
    public static final String ERR_IF_TIMEOUT       = "IF_TIMEOUT";        // IF 응답 대기 타임아웃 (상대 처리 여부 모름)
    public static final String ERR_IF_HTTP_5XX      = "IF_HTTP_5XX";       // 상대 서버 오류 (HTTP 5xx)
    public static final String ERR_IF_HTTP_4XX      = "IF_HTTP_4XX";       // 상대가 요청 거절 (HTTP 4xx)
    public static final String ERR_IF_RESULT_FAIL   = "IF_RESULT_FAIL";    // 상대가 실패 RESULT_CD 로 응답
    public static final String ERR_IF_CALL_ERROR    = "IF_CALL_ERROR";     // IF 호출 중 기타 예외
    public static final String ERR_INTAKE_FAIL      = "INTAKE_FAIL";       // 적재 오류 (INTAKE)
    public static final String ERR_DATA_NOT_FOUND   = "DATA_NOT_FOUND";    // 처리에 필요한 데이터 없음
    public static final String ERR_BIN_CONVERT_FAIL = "BIN_CONVERT_FAIL";  // To Bin 변환 오류
    public static final String ERR_SYSTEM_ERROR     = "SYSTEM_ERROR";      // 그 외 시스템 오류
    /* ----- IF-06 Agent 처리상태 입력 요청 ----- */
    public static final String AGENT_STATUS            = "AGENT_STATUS";   // 요청 필드 : 처리 상태
    public static final String AGENT_STATUS_PROCESSING = "P";              // 처리 중
    public static final String AGENT_STATUS_DONE       = "Y";              // 처리 완료
    public static final String AGENT_STATUS_FAILED     = "F";              // 처리 실패
    /** ctx 에 true 로 두면 이 처리의 이력 변경에서 IF-06 을 호출하지 않는다 (중복 청구 반려 등) */
    public static final String AGENT_STATUS_SKIP       = "AGENT_STATUS_SKIP";

    public static final String EXEC_TYPE_CD        = "EXEC_TYPE_CD";        // 실행 유형 (BATCH / MANUAL)
    public static final String EXEC_TYPE_BATCH     = "BATCH";               // 배치(스케줄) 실행
    public static final String EXEC_TYPE_MANUAL    = "MANUAL";              // 즉시 실행 (챗봇 등 수동 요청)

    /* ---- 실행 락 (STOCK_AGENT_LOCK) : 배치/챗봇/다중 서버 동시 실행 방지 ---- */
    public static final String LOCK_TRANSFER       = "TRANSFER_NEW";        // 신규이체 프로세스 락 이름
    public static final String LOCK_FOLLOWUP       = "TRANSFER_FOLLOWUP";   // 후속처리 프로세스 락 이름
    public static final String RESULT_ALREADY_RUNNING = "ALREADY_RUNNING";  // 다른 실행이 진행 중이라 건너뜀
    public static final String RESULT_LOCK_LOST    = "LOCK_LOST";           // 실행 중 락을 잃어 중단

    /* ----- PROCESS_TYPE_CD 처리유형 ----- */
    public static final String PROCESS_TYPE_NEW_TRANSFER  = "NEW_TRANSFER";  // 신규이체
    public static final String PROCESS_TYPE_RETURN        = "RETURN";        // 반품
    public static final String PROCESS_TYPE_ZERO_DELIVERY = "ZERO_DELIVERY"; // 택배 0개 수량

    /* ----- STEP_CD 처리단계 ----- */
    public static final String STEP_INTAKE                  = "INTAKE";                  // 원본 FCT 적재
    public static final String STEP_STOCK_CHECK           = "STOCK_CHECK";           // 가용재고 확인
    public static final String STEP_ERP_MAPPING             = "ERP_MAPPING";             // ERP 변환 및 FCT 적재
    public static final String STEP_ERP_TRANSFER            = "ERP_TRANSFER";            // ERP 이체, 역이체
    public static final String STEP_GEMS_APPROVAL           = "GEMS_APPROVAL";           // EMS To Bin 변경 및 이체승인
    public static final String STEP_ORIGINAL_TRANSFER_CHECK = "ORIGINAL_TRANSFER_CHECK"; // 후속 건 원이체 존재여부 확인
    public static final String STEP_GEMS_RESTORE            = "GEMS_RESTORE";            // EMS To Bin 원복
    public static final String STEP_GEMS_REJECT             = "GEMS_REJECT";             // EMS 반려

    /* ----- STATUS_CD 처리상태 ----- */
    public static final String STATUS_PENDING    = "PENDING";     // 처리 대기 (챗봇 수신 후 아직 이체 처리 전)
    public static final String STATUS_IN_PROGRESS = "IN_PROGRESS"; // 처리중
    public static final String STATUS_SUCCESS     = "SUCCESS";     // 성공
    public static final String STATUS_REJECTED    = "REJECTED";    // 반려
    public static final String STATUS_ERROR       = "ERROR";       // 기술오류
    public static final String STATUS_UNKNOWN     = "UNKNOWN";     // 결과 미확인
    public static final String STATUS_ERROR_CONFIRMED = "ERROR_CONFIRMED"; // 재시도 횟수 초과, 최종 오류 확정 (종료)

    /* ----- 처리 결과 구분 (실행 요약 집계용) ----- */
    public static final String OUT_FULL      = "FULL";      // 신규이체 완료 (전량)
    public static final String OUT_RESUME    = "RESUME";    // 중단된 EMS 단계(승인/원복) 재시도 성공
    public static final String OUT_RESTORED  = "RESTORED";  // 후속처리 역이체 + To Bin 원복 완료
    public static final String OUT_REJECT    = "REJECT";
    public static final String OUT_DUPLICATE = "DUPLICATE";
    public static final String OUT_HOLD      = "HOLD";      // ERP 결과 미확인 이력 -> 보류
    public static final String OUT_SKIP      = "SKIP";      // 처리 대상 아님
    public static final String EXCLUDED_IN_LIST   = "EXCLUDED_IN_LIST";   // IF-1 수신 목록 내 중복으로 제외한 건수
    public static final String EXCLUDED_RECEIVED  = "EXCLUDED_RECEIVED";  // 이미 접수(STOCK_NEW_FCT)된 건으로 제외한 건수
    public static final String OUT_ERROR     = "ERROR";
    public static final String OUT_UNKNOWN   = "UNKNOWN";
    public static final String OUT_CONFIRMED = "ERROR_CONFIRMED"; // 재시도 초과로 최종 오류 확정

    /* =====================================================================
     * 4~6. 매핑 마스터
     * ===================================================================== */
    public static final String ERP_FIELD_NM  = "ERP_FIELD_NM";   // STOCK_FIELD_MAP_MST
    public static final String GEMS_FIELD_NM = "GEMS_FIELD_NM";
    public static final String ERP_PLANT     = "ERP_PLANT";      // STOCK_CODE_MAP_MST
    public static final String ERP_SL        = "ERP_SL";
    public static final String GEMS_LOCATION      = "GEMS_LOCATION";      // STOCK_CODE_MAP_MST 조회 키 (EMS 창고 : LOCATION / TO_LOCATION)
    public static final String GEMS_SITEID        = "GEMS_SITEID";        // STOCK_CODE_MAP_MST 조회 키 (EMS 사업장 : REQUEST_SITEID / TO_SITEID)
    public static final String MSG_TYPE_CD   = "MSG_TYPE_CD";    // STOCK_MSG_MAP_MST
    public static final String MSG_CD        = "MSG_CD";
    public static final String MSG_TEXT      = "MSG_TEXT";

    /* ----- STOCK_MSG_MAP_MST 반려 메시지 (마스터에 없으면 기본 문구 사용) ----- */
    public static final String MSG_TYPE_INTERNAL  = "INTERNAL";  // Agent 내부 업무 반려 (MSG_CD = 반려가 발생한 단계 등)
    public static final String MSG_TYPE_EXTERNAL  = "EXTERNAL";  // IF 응답 업무 반려 (MSG_CD = IF 응답코드 RESULT_CD, 예: 201, 401)
    public static final String MSG_TYPE_COMMON    = "COMMON";    // 기술 오류 안내 문구 (MSG_CD = ERROR / ERROR_CONFIRMED)
    public static final String MSG_TYPE_MANUAL    = "MANUAL";  // 챗봇 즉시 실행 안내 문구 (MSG_CD = 건별 결과 코드)

    /* ----- 챗봇 이체요청 API (TransferManualService) ----- */
    public static final String MODE_RECEIVE       = "RECEIVE";   // 수신 : partreq_oids 없음
    public static final String MODE_EXECUTE       = "EXECUTE";   // 실행 : partreq_oids 있음
    public static final String API_SUCCESS        = "SUCCESS";   // 전부 성공/실행
    public static final String API_PARTIAL        = "PARTIAL";   // 일부 실행
    public static final String API_FAIL           = "FAIL";      // 전부 미실행/실패
    public static final String ITEM_EXECUTED        = "EXECUTED";         // 실행 시작
    public static final String ITEM_ALREADY_RUNNING = "ALREADY_RUNNING";  // 처리중
    public static final String ITEM_COMPLETED       = "COMPLETED";        // 처리 완료
    public static final String ITEM_REJECTED        = "REJECTED";         // 반려 처리됨
    public static final String ITEM_ERROR           = "ERROR";            // 처리 중 오류
    public static final String ITEM_NOT_FOUND       = "NOT_FOUND";        // 이체요청 건을 찾을 수 없음
    public static final String SKIPPED_PENDING      = "SKIPPED_PENDING";  // 실행 요청하지 않은 건 (PENDING 은 다음 배치에서 처리)
    public static final String DEFAULT_MSG_ITEM_EXECUTED        = "실행 시작";
    public static final String DEFAULT_MSG_ITEM_ALREADY_RUNNING = "해당 이체요청 건은 현재 Agent에서 처리 중인 건으로, 즉시 실행이 불가합니다.";
    public static final String DEFAULT_MSG_ITEM_COMPLETED       = "해당 이체요청 건은 이미 처리가 완료된 건으로, 즉시 실행이 불가합니다.";
    public static final String DEFAULT_MSG_ITEM_REJECTED        = "해당 이체요청 건은 반려 처리된 건으로, 즉시 실행이 불가합니다.";
    public static final String DEFAULT_MSG_ITEM_ERROR     = "해당 이체요청 건은 처리 중 오류가 발생한 건으로, 즉시 실행이 불가합니다.";
    public static final String DEFAULT_MSG_ITEM_NOT_FOUND       = "해당 이체요청 건을 찾을 수 없습니다.";
    public static final String MSG_CD_ERROR            = "ERROR";            // ERROR, UNKNOWN 이력의 AGENT_REJT_REASON 문구
    public static final String MSG_CD_ERROR_CONFIRMED  = "ERROR_CONFIRMED";  // 재시도 초과 최종 오류 확정 이력의 문구
    public static final String DEFAULT_MSG_ERROR           = "기술 오류로 처리가 실패하였습니다. 다음 배치에서 자동 재시도할 예정입니다.";
    public static final String DEFAULT_MSG_ERROR_CONFIRMED = "기술 오류로 2회 재시도 하였으나 최종 실패하였습니다. 관리자에게 문의해 주세요.";
    public static final String MSG_CD_ERP_MAPPING = "ERP_MAPPING";                // ERP 코드 매핑 정보 없음 반려
    public static final String MSG_CD_STOCK_CHECK = "STOCK_CHECK";                // 가용재고 부족 반려
    public static final String MSG_CD_ORIGINAL_TRANSFER_CHECK = "ORIGINAL_TRANSFER_CHECK";   // 원이체 미확인 (후속처리)
    public static final String MSG_CD_DUPLICATE   = "DUPLICATE";
    public static final String MSG_CD_NO_STOCK    = "NO_STOCK";
    public static final String MSG_CD_INVALID_QTY = "INVALID_QTY";
    public static final String MSG_CD_SHORT_STOCK = "SHORT_STOCK";

    public static final String DEFAULT_MSG_ERP_MAPPING = "ERP 이체에 필요한 코드의 매핑 정보가 없어 이체 요청을 전송하지 못했습니다.";
    public static final String DEFAULT_MSG_STOCK_CHECK = "가용재고가 요청 수량보다 부족하여 반려합니다.";
    public static final String DEFAULT_MSG_ORIGINAL_TRANSFER_CHECK =
            "원이체 건이 확인되지 않아 수동 이체된 건으로 추정됩니다. 역이체 및 원복 처리를 수동으로 진행해주세요.";
    public static final String DEFAULT_MSG_DUPLICATE   = "중복 이체 청구";
    public static final String DEFAULT_MSG_NO_STOCK    = "가용재고 없음";
    public static final String DEFAULT_MSG_INVALID_QTY = "요청수량 오류";
    public static final String DEFAULT_MSG_SHORT_STOCK = "가용재고 부족 (부분이체 불가)";

    /* 외부 IF 실패 반려 : 응답코드 문구도 응답 메시지도 없을 때 쓰는 문구 (IF-03, MSG_TYPE_CD = EXTERNAL) */
    public static final String MSG_CD_ERP_FAIL            = "ERP_FAIL";
    public static final String MSG_CD_REVERSE_FAIL        = "REVERSE_FAIL";
    /* 후속처리 반려 (IF-05) */
    public static final String MSG_CD_ORIGINAL_NOT_FOUND  = "ORIGINAL_NOT_FOUND";
    public static final String MSG_CD_MAPPING_FAIL        = "MAPPING_FAIL";

    public static final String DEFAULT_MSG_ERP_FAIL           = "ERP 재고 이체 실패";
    public static final String DEFAULT_MSG_REVERSE_FAIL       = "ERP 재고 역이체 실패";
    public static final String DEFAULT_MSG_ORIGINAL_NOT_FOUND = DEFAULT_MSG_ORIGINAL_TRANSFER_CHECK;
    public static final String DEFAULT_MSG_MAPPING_FAIL       = "역이체 변환 실패";

    /* =====================================================================
     * 외부 IF 요청/응답 키
     * ===================================================================== */

    /**
     * IF-02 To Bin 변경 및 이체승인 / IF-04 To Bin 원복 요청 필드.
     * PARTREQ_OID, TRANS_QTY(이동수량), TO_BIN(변경한 To Bin), TO_BASKET, TRANS_COST(이체단가),
     * TO_SITEID(이체사업장), LOCATION(창고), TRANS_REQBY_NM(이체요청자)
     */
    public static final List<String> BIN_REQUEST_FIELDS = Collections.unmodifiableList(Arrays.asList(
            PARTREQ_OID, TRANS_QTY, TO_BIN, TO_BASKET, TRANS_COST, TO_SITEID, LOCATION, TRANS_REQBY_NM));

    /**
     * IF-02 : ERP 재고 이체 완료 후 To Bin 의 세 번째 자리 값을 바꿔서 요청한다.
     * 예) TB-01-1-55 -> TB-01-8-55 ('-' 로 나눈 세 번째 값)
     */
    public static final String BIN_DELIMITER             = "-";
    public static final int    APPROVAL_BIN_SEGMENT_IDX  = 2;    // 0 부터 셈 -> 세 번째 자리
    public static final String APPROVAL_BIN_SEGMENT_VALUE = "8";

    /* runExternalStep 결과 Map 의 내부 키 (테이블 컬럼 아님) */
    public static final String STEP_RESPONDED = "_RESPONDED"; // 상대 시스템이 응답했는지 (true/false)
    public static final String IF_SUCCESS     = "_SUCCESS";   // 응답의 성공 여부 필드로 판단한 결과 (true/false). 없으면 RESULT_CD 로 판단

    /* IF-02(이체승인), IF-03(이체반려), IF-04(To Bin 원복) 응답 키 */
    public static final String EMS_IF_SUCYN = "IF_SUCYN";     // 처리 성공 여부 (Y / N)
    public static final String EMS_IF_MSG   = "IF_MSG";       // 처리 메시지 (message 가 없을 때 사용)
    public static final String EMS_CODE     = "code";         // 응답코드 (성공 200, 실패 예: 203)   -> RESULT_CD
    public static final String EMS_MESSAGE  = "message";      // 응답메시지                           -> RESULT_MSG

    /**
     * 외부 응답의 RESULT_CD 가 이 값 중 하나이면 성공.
     * RESULT_CD 가 없으면 HTTP 2xx 만으로 성공 처리한다.
     */
    public static final Set<String> SUCCESS_RESULT_CODES = Collections.unmodifiableSet(
            new HashSet<String>(Arrays.asList("S", "SUCCESS", "0000", "200")));
}
