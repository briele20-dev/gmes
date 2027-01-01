-- =====================================================================
-- STOCK_NEW_FCT From/To 창고, 사업장 컬럼 추가 (Oracle, 이미 만든 테이블용)
--   추가 : LOCATION_NM, REQUEST_SITEID, REQUEST_SITEID_NM, TO_LOCATION
--   LOCATION(From 창고 코드), TO_LOCATION_NM(To 창고 명)은 주석만 바꾼다.
--
-- 새로 만드는 DB 는 STOCK_TRANSFER_DDL.sql 만 실행하면 되고 이 파일은 필요 없다.
-- 새 애플리케이션을 배포하기 전에 한 번만 실행한다 (컬럼이 없으면 INTAKE 적재가 ORA-00904 로 실패한다).
-- 기존 행의 추가 컬럼은 NULL 로 남는다.
-- =====================================================================
WHENEVER SQLERROR EXIT FAILURE ROLLBACK

-- 1. 컬럼 추가
ALTER TABLE STOCK_NEW_FCT ADD (
    LOCATION_NM          VARCHAR2(100),
    REQUEST_SITEID       VARCHAR2(30),
    REQUEST_SITEID_NM    VARCHAR2(100),
    TO_LOCATION          VARCHAR2(30)
);

-- 2. 컬럼 주석
COMMENT ON COLUMN STOCK_NEW_FCT.LOCATION IS 'From 창고 코드';
COMMENT ON COLUMN STOCK_NEW_FCT.LOCATION_NM IS 'From 창고 명';
COMMENT ON COLUMN STOCK_NEW_FCT.REQUEST_SITEID IS 'From 사업장 코드';
COMMENT ON COLUMN STOCK_NEW_FCT.REQUEST_SITEID_NM IS 'From 사업장 명';
COMMENT ON COLUMN STOCK_NEW_FCT.TO_LOCATION IS 'To 창고 코드';
COMMENT ON COLUMN STOCK_NEW_FCT.TO_LOCATION_NM IS 'To 창고 명';

-- 3. [TEMP] 테스트 테이블은 DROP 후 TEST_STOCK_NEW_FCT_EMS.sql 로 다시 만든다.
--    (다시 만들지 않으면 request-list-source=DB 조회가 ORA-00904 로 실패한다)

-- 4. 결과 확인
SELECT COLUMN_NAME, DATA_TYPE, DATA_LENGTH
  FROM USER_TAB_COLUMNS
 WHERE TABLE_NAME = 'STOCK_NEW_FCT'
   AND COLUMN_NAME IN ('LOCATION', 'LOCATION_NM', 'REQUEST_SITEID', 'REQUEST_SITEID_NM', 'TO_LOCATION', 'TO_LOCATION_NM')
 ORDER BY COLUMN_ID;
