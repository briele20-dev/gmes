-- =====================================================================
-- [TEMP] 1번 IF(EMS 재고 이체 청구목록 조회) 연동 전 테스트용
--   transfer.test.request-list-source=DB 로 설정하면
--   runTransferProcess 가 1번 IF 대신 이 테이블을 조회한다.
--   EMS 연동 완료 후 테이블과 관련 코드 삭제.
-- =====================================================================

-- 0. 이전에 만든 테스트 테이블이 있으면 삭제 후 다시 생성
-- DROP TABLE STOCK_NEW_FCT_EMS;

-- 1. 1번 IF 응답 필드(selectTestEmsRequestList 조회 컬럼)와 같은 구조
--    STOCK_NEW_FCT 에서 Agent 가 채우는 EXEC_TYPE_CD, CREATE_DT, ETL_DT 는 두지 않는다.
--    PK 는 두지 않는다 : 같은 응답 안의 중복(PARTREQ_OID) 케이스도 테스트하기 위함
CREATE TABLE STOCK_NEW_FCT_EMS (
    PARTREQ_OID        VARCHAR2(50),                -- EMS 식별키
    PROCESS_TYPE_CD    VARCHAR2(20),                -- 처리유형 코드 (Agent 가 NEW_TRANSFER 로 덮어쓴다)
    SN_TYPE            VARCHAR2(30),                -- S/N TYPE
    LOCATION           VARCHAR2(30),                -- 창고
    ITEMNUM            VARCHAR2(50),                -- 자재코드
    DESCRIPTION        VARCHAR2(300),               -- 품명
    STANDARD           VARCHAR2(500),               -- 규격
    CURBAL             NUMBER(18,3),                -- 총 재고
    REQUEST_CURBAL     NUMBER(18,3),                -- 현 재고
    LINE_INV           NUMBER(18,3),                -- 라인 재고
    BINNUM             VARCHAR2(50),                -- BINNUM
    BASKET             VARCHAR2(50),                -- 선반코드
    LASTCODE           NUMBER(18,4),                -- 단가
    STATUS_NM          VARCHAR2(30),                -- 이체상태
    TRANS_REQ_DT       VARCHAR2(20),                -- 이체요청시간
    TO_SITEID          VARCHAR2(30),                -- To 사업장 코드
    TO_SITEID_NM       VARCHAR2(30),                -- To 사업장
    TRANS_LINE         VARCHAR2(50),                -- 이체라인
    TRANS_AREA         VARCHAR2(50),                -- 이체공정
    TO_LOCATION_NM     VARCHAR2(30),                -- 이체창고
    TRANS_QTY          NUMBER(18,3),                -- 요청수량
    TO_BIN             VARCHAR2(50),                -- To Bin
    TO_BASKET          VARCHAR2(50),                -- To Basket
    TRANS_COST         NUMBER(18,4),                -- 이체단가
    MAXREC_DT          VARCHAR2(20),                -- 최종입고일
    REQNUM             VARCHAR2(50),                -- 청구번호
    WONO               VARCHAR2(50),                -- WO 번호
    TRANS_REQBY_NM     VARCHAR2(100),               -- 이체요청자
    TRANS_REJT_REASON  VARCHAR2(1000),              -- 반려사유
    TRANS_DT           VARCHAR2(20)                 -- 이체완료시간
);

-- 2. 테스트용 코드 매핑 (없으면 ERP_MAPPING 단계에서 ERROR)
--    GEMS_LOCATION(From 창고) / GEMS_TO_SITEID(To 사업장) -> ERP_PLANT, ERP_SL
--    STOCK_RESTORE_FCT.TO_SITEID 도 LOCATION 으로 이 매핑에서 구한다.
INSERT INTO STOCK_CODE_MAP_MST (GEMS_LOCATION, GEMS_TO_SITEID, ERP_PLANT, ERP_SL, REGR_ID, REG_DTTM)
SELECT 'WH01', 'SL01', '1000', '1100', 'TEST', SYSDATE FROM DUAL
 WHERE NOT EXISTS (SELECT 1 FROM STOCK_CODE_MAP_MST
                    WHERE GEMS_LOCATION = 'WH01' AND GEMS_TO_SITEID = 'SL01'
                      AND ERP_PLANT = '1000' AND ERP_SL = '1100');

-- 3. 테스트 케이스
--    TEST-001 전량이체   : 가용 = 100 - 20 = 80 >= 요청 50
--    TEST-002 반려(부족) : 가용 = 30 - 10  = 20 <  요청 50 (부분이체 없음)
--    TEST-003 반려(재고) : 가용 = 10 - 10  = 0
--    TEST-004 반려(기반려): TRANS_REJT_REASON 존재
--    TEST-005 반려(수량) : 요청수량 0
--    TEST-001 (2번째 행) : 같은 응답 안의 중복 -> SKIP
--    (PROCESS_TYPE_CD 는 Agent 가 NEW_TRANSFER 로 덮어쓴다)
--    TO_BIN 은 세 번째 자리가 숫자인 'XX-NN-N-NN' 형식 (후속처리 원복 때 변경 Bin 계산에 사용)

INSERT INTO STOCK_NEW_FCT_EMS (PARTREQ_OID, PROCESS_TYPE_CD, SN_TYPE, LOCATION, ITEMNUM, DESCRIPTION, STANDARD, CURBAL, REQUEST_CURBAL, LINE_INV, BINNUM, BASKET, LASTCODE, STATUS_NM, TRANS_REQ_DT, TO_SITEID, TO_SITEID_NM, TRANS_LINE, TRANS_AREA, TO_LOCATION_NM, TRANS_QTY, TO_BIN, TO_BASKET, TRANS_COST, MAXREC_DT, REQNUM, WONO, TRANS_REQBY_NM, TRANS_REJT_REASON, TRANS_DT)
VALUES ('TEST-001', 'NEW_TRANSFER', 'MOVE', 'WH01', 'MAT-0001', '베어링', '6205ZZ',
        100, 100, 20, 'B-01', 'BK-0001', 1500.5, '이체요청', '20261129090000', 'SL01', 'SL01', 'LINE-1', 'AREA-1', '1000',
        50, 'TB-11-1-01', 'TBK-0001', 1500.5, '20261101000000', 'REQ-0001', 'WO-0001', '홍길동', NULL, NULL);

INSERT INTO STOCK_NEW_FCT_EMS (PARTREQ_OID, PROCESS_TYPE_CD, SN_TYPE, LOCATION, ITEMNUM, DESCRIPTION, STANDARD, CURBAL, REQUEST_CURBAL, LINE_INV, BINNUM, BASKET, LASTCODE, STATUS_NM, TRANS_REQ_DT, TO_SITEID, TO_SITEID_NM, TRANS_LINE, TRANS_AREA, TO_LOCATION_NM, TRANS_QTY, TO_BIN, TO_BASKET, TRANS_COST, MAXREC_DT, REQNUM, WONO, TRANS_REQBY_NM, TRANS_REJT_REASON, TRANS_DT)
VALUES ('TEST-002', 'NEW_TRANSFER', 'MOVE', 'WH01', 'MAT-0002', '오링', 'P-20',
        30, 30, 10, 'B-02', 'BK-0002', 1500.5, '이체요청', '20261129090100', 'SL01', 'SL01', 'LINE-1', 'AREA-1', '1000',
        50, 'TB-11-1-02', 'TBK-0002', 1500.5, '20261101000000', 'REQ-0002', 'WO-0002', '홍길동', NULL, NULL);

INSERT INTO STOCK_NEW_FCT_EMS (PARTREQ_OID, PROCESS_TYPE_CD, SN_TYPE, LOCATION, ITEMNUM, DESCRIPTION, STANDARD, CURBAL, REQUEST_CURBAL, LINE_INV, BINNUM, BASKET, LASTCODE, STATUS_NM, TRANS_REQ_DT, TO_SITEID, TO_SITEID_NM, TRANS_LINE, TRANS_AREA, TO_LOCATION_NM, TRANS_QTY, TO_BIN, TO_BASKET, TRANS_COST, MAXREC_DT, REQNUM, WONO, TRANS_REQBY_NM, TRANS_REJT_REASON, TRANS_DT)
VALUES ('TEST-003', 'NEW_TRANSFER', 'MOVE', 'WH01', 'MAT-0003', '볼트', 'M8x20',
        10, 10, 10, 'B-03', 'BK-0003', 1500.5, '이체요청', '20261129090200', 'SL01', 'SL01', 'LINE-1', 'AREA-1', '1000',
        5, 'TB-11-1-03', 'TBK-0003', 1500.5, '20261101000000', 'REQ-0003', 'WO-0003', '홍길동', NULL, NULL);

INSERT INTO STOCK_NEW_FCT_EMS (PARTREQ_OID, PROCESS_TYPE_CD, SN_TYPE, LOCATION, ITEMNUM, DESCRIPTION, STANDARD, CURBAL, REQUEST_CURBAL, LINE_INV, BINNUM, BASKET, LASTCODE, STATUS_NM, TRANS_REQ_DT, TO_SITEID, TO_SITEID_NM, TRANS_LINE, TRANS_AREA, TO_LOCATION_NM, TRANS_QTY, TO_BIN, TO_BASKET, TRANS_COST, MAXREC_DT, REQNUM, WONO, TRANS_REQBY_NM, TRANS_REJT_REASON, TRANS_DT)
VALUES ('TEST-004', 'NEW_TRANSFER', 'MOVE', 'WH01', 'MAT-0004', '너트', 'M8',
        100, 100, 0, 'B-04', 'BK-0004', 1500.5, '이체요청', '20261129090300', 'SL01', 'SL01', 'LINE-1', 'AREA-1', '1000',
        10, 'TB-11-1-04', 'TBK-0004', 1500.5, '20261101000000', 'REQ-0004', 'WO-0004', '홍길동', 'EMS 요청자 취소', NULL);

INSERT INTO STOCK_NEW_FCT_EMS (PARTREQ_OID, PROCESS_TYPE_CD, SN_TYPE, LOCATION, ITEMNUM, DESCRIPTION, STANDARD, CURBAL, REQUEST_CURBAL, LINE_INV, BINNUM, BASKET, LASTCODE, STATUS_NM, TRANS_REQ_DT, TO_SITEID, TO_SITEID_NM, TRANS_LINE, TRANS_AREA, TO_LOCATION_NM, TRANS_QTY, TO_BIN, TO_BASKET, TRANS_COST, MAXREC_DT, REQNUM, WONO, TRANS_REQBY_NM, TRANS_REJT_REASON, TRANS_DT)
VALUES ('TEST-005', 'NEW_TRANSFER', 'MOVE', 'WH01', 'MAT-0005', '와셔', 'M8',
        100, 100, 0, 'B-05', 'BK-0005', 1500.5, '이체요청', '20261129090400', 'SL01', 'SL01', 'LINE-1', 'AREA-1', '1000',
        0, 'TB-11-1-05', 'TBK-0005', 1500.5, '20261101000000', 'REQ-0005', 'WO-0005', '홍길동', NULL, NULL);

INSERT INTO STOCK_NEW_FCT_EMS (PARTREQ_OID, PROCESS_TYPE_CD, SN_TYPE, LOCATION, ITEMNUM, DESCRIPTION, STANDARD, CURBAL, REQUEST_CURBAL, LINE_INV, BINNUM, BASKET, LASTCODE, STATUS_NM, TRANS_REQ_DT, TO_SITEID, TO_SITEID_NM, TRANS_LINE, TRANS_AREA, TO_LOCATION_NM, TRANS_QTY, TO_BIN, TO_BASKET, TRANS_COST, MAXREC_DT, REQNUM, WONO, TRANS_REQBY_NM, TRANS_REJT_REASON, TRANS_DT)
VALUES ('TEST-001', 'NEW_TRANSFER', 'MOVE', 'WH01', 'MAT-0001', '베어링', '6205ZZ',
        100, 100, 20, 'B-01', 'BK-0001', 1500.5, '이체요청', '20261129090500', 'SL01', 'SL01', 'LINE-1', 'AREA-1', '1000',
        50, 'TB-11-1-01', 'TBK-0001', 1500.5, '20261101000000', 'REQ-0001', 'WO-0001', '홍길동', NULL, NULL);

COMMIT;

-- =====================================================================
-- 재테스트 전 처리 결과 초기화 (테스트 PARTREQ_OID 만 삭제)
--   처리 이력이 남아 있으면 다음 실행 때 중복/보류/승인 재시도로 분기된다.
--   FK 순서 : 자식(RESTORE, PROCESS, MAPPED, FU) -> 부모(NEW)
-- =====================================================================
-- DELETE FROM STOCK_RESTORE_FCT WHERE PARTREQ_OID LIKE 'TEST-%';
-- DELETE FROM STOCK_PROCESS_FCT WHERE PARTREQ_OID LIKE 'TEST-%';
-- DELETE FROM STOCK_MAPPED_FCT  WHERE PARTREQ_OID LIKE 'TEST-%';
-- DELETE FROM STOCK_FU_FCT      WHERE PARTREQ_OID LIKE 'TEST-%';
-- DELETE FROM STOCK_NEW_FCT     WHERE PARTREQ_OID LIKE 'TEST-%';
-- COMMIT;

-- 결과 확인
-- SELECT PARTREQ_OID, EXEC_TYPE_CD, TRANS_QTY, TO_BIN, CREATE_DT FROM STOCK_NEW_FCT WHERE PARTREQ_OID LIKE 'TEST-%';
-- SELECT PARTREQ_OID, PROCESS_ID, STEP_CD, STATUS_CD, RESULT_CD, RESULT_MSG, AGENT_REJT_REASON, CREATE_DT
--   FROM STOCK_PROCESS_FCT
--  WHERE PARTREQ_OID LIKE 'TEST-%'
--  ORDER BY LOG_ID;

-- =====================================================================
-- EMS 연동 완료 후 삭제
-- =====================================================================
-- DROP TABLE STOCK_NEW_FCT_EMS;
