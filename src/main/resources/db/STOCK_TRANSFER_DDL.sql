-- =====================================================================
-- 재고이체 Agent 테이블 (Oracle)
-- 컬럼 길이/타입은 예시. EMS/ERP 실제 규격에 맞게 조정.
--
-- 테이블 (생성 순서 = 부모 -> 자식)
--   1. STOCK_NEW_FCT        재고이체 신규 팩트 (1번 IF 응답 적재)
--   2. STOCK_FU_FCT         재고이체 후속 팩트 (5번 IF 응답 적재)
--   3. STOCK_MAPPED_FCT     재고이체 변환 팩트 (ERP 요청 데이터, 처리 단위 헤더)
--   4. STOCK_PROCESS_FCT    재고이체 상태 이력
--   5. STOCK_FIELD_MAP_MST / STOCK_CODE_MAP_MST / STOCK_MSG_MAP_MST  매핑 마스터
--
-- PK
--   STOCK_NEW_FCT.PARTREQ_OID / STOCK_FU_FCT.FOLLOWUP_ID
--   STOCK_MAPPED_FCT.PROCESS_ID / STOCK_PROCESS_FCT.LOG_ID
-- FK
--   STOCK_FU_FCT.PARTREQ_OID       -> STOCK_NEW_FCT.PARTREQ_OID
--   STOCK_MAPPED_FCT.PARTREQ_OID   -> STOCK_NEW_FCT.PARTREQ_OID
--   STOCK_MAPPED_FCT.FOLLOWUP_ID   -> STOCK_FU_FCT.FOLLOWUP_ID
--   STOCK_PROCESS_FCT.PROCESS_ID   -> STOCK_MAPPED_FCT.PROCESS_ID
--   STOCK_PROCESS_FCT.PARTREQ_OID  -> STOCK_NEW_FCT.PARTREQ_OID
--   STOCK_PROCESS_FCT.FOLLOWUP_ID  -> STOCK_FU_FCT.FOLLOWUP_ID
--
--   (STOCK_CODE_MAP_MST 는 CREATE_DT/ETL_DT 대신 REGR_ID, REG_DTTM, MODR_ID, MOD_DTTM 을 쓴다)
--
-- 주의 : FK 때문에 데이터 입력 순서는 NEW_FCT -> MAPPED_FCT(헤더) -> PROCESS_FCT 여야 한다.
--        STOCK_PROCESS_FCT.PROCESS_ID 는 STOCK_MAPPED_FCT.PROCESS_ID 를 참조하는 것으로 해석했다.
--        (STOCK_MAPPED_FCT 의 PI_* 컬럼은 ERP_MAPPING 단계에서 채워지므로 NULL 허용)
-- =====================================================================

-- ---------------------------------------------------------------------
-- (기존 환경 재생성 시) 자식 -> 부모 순서로 삭제 후 아래 CREATE 실행
-- ---------------------------------------------------------------------
-- DROP TABLE STOCK_PROCESS_FCT;
-- DROP TABLE STOCK_MAPPED_FCT;
-- DROP TABLE STOCK_FU_FCT;
-- DROP TABLE STOCK_NEW_FCT;
-- DROP TABLE STOCK_RAW_FCT;        -- 이전 명칭
-- DROP TABLE STOCK_RAW_FCT_EMS;    -- 이전 테스트 테이블 (TEST_STOCK_NEW_FCT_EMS.sql 로 대체)

-- 1. STOCK_NEW_FCT 재고이체 신규 팩트 테이블 (1번 IF 응답 필드와 동일)
CREATE TABLE STOCK_NEW_FCT (
    PARTREQ_OID          VARCHAR2(50)   NOT NULL,  -- EMS 식별키
    PROCESS_TYPE_CD      VARCHAR2(20)   NOT NULL,  -- 처리유형 코드 (NEW_TRANSFER)
    SN_TYPE              VARCHAR2(30),             -- S/N TYPE
    LOCATION             VARCHAR2(30),             -- 창고
    ITEMNUM              VARCHAR2(50),             -- 자재코드
    DESCRIPTION          VARCHAR2(300),            -- 품명
    STANDARD             VARCHAR2(500),            -- 규격
    CURBAL               NUMBER(18,3),             -- 총 재고
    REQUEST_CURBAL       NUMBER(18,3),             -- 현 재고
    LINE_INV             NUMBER(18,3),             -- 라인 재고
    BINNUM               VARCHAR2(50),             -- BINNUM
    BASKET               VARCHAR2(50),             -- 선반코드
    LASTCODE             NUMBER(18,4),             -- 단가
    STATUS_NM            VARCHAR2(30),             -- 이체상태
    TRANS_REQ_DT         VARCHAR2(20),             -- 이체요청시간 (EMS 원문)
    TO_SITEID            VARCHAR2(30),             -- To 사업장 코드
    TO_SITEID_NM         VARCHAR2(30),             -- To 사업장
    TRANS_LINE           VARCHAR2(50),             -- 이체라인
    TRANS_AREA           VARCHAR2(50),             -- 이체공정
    TO_LOCATION_NM       VARCHAR2(30),             -- 이체창고
    TRANS_QTY            NUMBER(18,3),             -- 요청수량
    TO_BIN               VARCHAR2(50),             -- To Bin
    TO_BASKET            VARCHAR2(50),             -- To Basket
    TRANS_COST           NUMBER(18,4),             -- 이체단가
    MAXREC_DT            VARCHAR2(20),             -- 최종입고일 (EMS 원문)
    REQNUM               VARCHAR2(50),             -- 청구번호
    WONO                 VARCHAR2(50),             -- WO 번호
    TRANS_REQBY_NM       VARCHAR2(100),            -- 이체요청자
    TRANS_REJT_REASON    VARCHAR2(1000),           -- 반려사유
    TRANS_DT             VARCHAR2(20),             -- 이체완료시간 (EMS 원문)
    CREATE_DT            DATE DEFAULT SYSDATE,     -- 최초 생성일시
    ETL_DT               DATE DEFAULT SYSDATE,     -- 최종 적재일시
    CONSTRAINT PK_STOCK_NEW_FCT PRIMARY KEY (PARTREQ_OID)
);

-- 2. STOCK_FU_FCT 재고이체 후속 팩트 테이블 (반품, 택배 0건 후속처리)
CREATE TABLE STOCK_FU_FCT (
    FOLLOWUP_ID          VARCHAR2(50)   NOT NULL,  -- 후속처리 식별키
    PARTREQ_OID          VARCHAR2(50)   NOT NULL,  -- EMS 식별키
    PROCESS_TYPE_CD      VARCHAR2(20)   NOT NULL,  -- 처리유형 코드 (RETURN / ZERO_DELIVERY)
    DELIVERYYN           VARCHAR2(10),             -- 상태
    YE_REQQTY            NUMBER(18,3),             -- 청구수량
    YE_DELIVERYQTY       NUMBER(18,3),             -- 택배수량
    YE_RTNQTY            NUMBER(18,3),             -- 반납수량
    TRANS_COMP_DT        VARCHAR2(20),             -- 이체완료시간 (EMS 원문)
    YE_DELIVERY_DT       VARCHAR2(20),             -- 택배완료시간 (EMS 원문)
    YE_RTNREJDESC        VARCHAR2(1000),           -- 변동사유
    YE_RTNDESCRIPTION    VARCHAR2(1000),           -- 반납사유
    EXCESSIVE_ASK_REASON VARCHAR2(1000),           -- 상세사유
    CREATE_DT            DATE DEFAULT SYSDATE,     -- 최초 생성일시
    ETL_DT               DATE DEFAULT SYSDATE,     -- 최종 적재일시
    CONSTRAINT PK_STOCK_FU_FCT PRIMARY KEY (FOLLOWUP_ID),
    CONSTRAINT FK_STOCK_FU_01 FOREIGN KEY (PARTREQ_OID) REFERENCES STOCK_NEW_FCT (PARTREQ_OID)
);
CREATE INDEX IX_STOCK_FU_FCT_01 ON STOCK_FU_FCT (PARTREQ_OID);
-- 기존 DB 변경 : ALTER TABLE STOCK_FU_FCT ADD (EXCESSIVE_ASK_REASON VARCHAR2(1000));

-- 3. STOCK_MAPPED_FCT 재고이체 변환 테이블
--    처리(PROCESS_ID) 시작 시 헤더 행(PROCESS_ID, PARTREQ_OID)을 먼저 만들고,
--    ERP_MAPPING 단계에서 PI_* 컬럼을 채운다.
CREATE TABLE STOCK_MAPPED_FCT (
    PROCESS_ID           VARCHAR2(30)   NOT NULL,  -- 처리 ID
    PARTREQ_OID          VARCHAR2(50)   NOT NULL,  -- EMS 식별키
    FOLLOWUP_ID          VARCHAR2(50),             -- 후속처리 식별키 (후속처리 건만)
    PROCESS_TYPE_CD      VARCHAR2(20)   NOT NULL,  -- 처리유형 코드 (NEW_TRANSFER / RETURN / ZERO_DELIVERY)
    FROM_SITEID_NM       VARCHAR2(30),             -- FROM 사업장명
    FROM_SITEID          VARCHAR2(30),             -- FROM 사업장
    PI_FWER              VARCHAR2(10),             -- From Plant
    PI_FLGO              VARCHAR2(10),             -- From Storage Location
    PI_TWER              VARCHAR2(10),             -- To Plant
    PI_TLGO              VARCHAR2(10),             -- To Storage Location
    PI_MATNR             VARCHAR2(40),             -- Material Number
    PI_MENGE             NUMBER(18,3),             -- Purchase Order Quantity
    PI_BWTAR             VARCHAR2(10),             -- Valuation Type
    PI_EKGRP             VARCHAR2(10),             -- Purchase Group
    PI_EKORG             VARCHAR2(10),             -- Purchasing Organization
    PI_ZZPURCHASER_ID    VARCHAR2(30),             -- Purchaser
    CREATE_DT            DATE DEFAULT SYSDATE,
    ETL_DT               DATE DEFAULT SYSDATE,
    CONSTRAINT PK_STOCK_MAPPED_FCT PRIMARY KEY (PROCESS_ID),
    CONSTRAINT FK_STOCK_MAPPED_01 FOREIGN KEY (PARTREQ_OID) REFERENCES STOCK_NEW_FCT (PARTREQ_OID),
    CONSTRAINT FK_STOCK_MAPPED_02 FOREIGN KEY (FOLLOWUP_ID) REFERENCES STOCK_FU_FCT (FOLLOWUP_ID)
);
CREATE INDEX IX_STOCK_MAPPED_FCT_01 ON STOCK_MAPPED_FCT (PARTREQ_OID);
CREATE INDEX IX_STOCK_MAPPED_FCT_02 ON STOCK_MAPPED_FCT (FOLLOWUP_ID);
-- 기존 DB 변경 : ALTER TABLE STOCK_MAPPED_FCT ADD (FROM_SITEID_NM VARCHAR2(30), FROM_SITEID VARCHAR2(30));
--   (ALTER 로는 컬럼 위치를 지정할 수 없어 맨 뒤에 추가됨. 순서가 중요하면 테이블 재생성)

-- 4. STOCK_PROCESS_FCT 재고이체 상태 이력 테이블
--    (PE_EXPPURCHASEORDER 삭제)
CREATE TABLE STOCK_PROCESS_FCT (
    LOG_ID               NUMBER(18)     NOT NULL,  -- 상태이력 ID
    PROCESS_ID           VARCHAR2(30)   NOT NULL,  -- 처리 ID
    PARTREQ_OID          VARCHAR2(50)   NOT NULL,  -- EMS 식별키
    FOLLOWUP_ID          VARCHAR2(50),             -- 후속처리 식별키 (후속처리 건만)
    PROCESS_TYPE_CD      VARCHAR2(20)   NOT NULL,  -- NEW_TRANSFER / RETURN / ZERO_DELIVERY
    STEP_CD              VARCHAR2(30)   NOT NULL,  -- INTAKE / STOCK_MAPPING / ERP_MAPPING / ERP_TRANSFER / GEMS_APPROVAL
                                                   -- ORIGINAL_TRANSFER_CHECK / GEMS_RESTORE / GEMS_REJECT
    STATUS_CD            VARCHAR2(20)   NOT NULL,  -- IN_PROGRESS / SUCCESS / REJECTED / ERROR / UNKNOWN / ERROR_CONFIRMED
    RESULT_CD            VARCHAR2(50),             -- 외부 응답코드
    RESULT_MSG           VARCHAR2(4000),           -- 외부 응답메시지
    GEMS_REQ_REASON      VARCHAR2(4000),           -- EMS 전송 사유 (EMS 반려 요청 GEMS_REJECT, 후속처리 원복 GEMS_RESTORE 일 때만 저장)
    CREATE_DT            DATE DEFAULT SYSDATE,
    ETL_DT               DATE DEFAULT SYSDATE,
    CONSTRAINT PK_STOCK_PROCESS_FCT PRIMARY KEY (LOG_ID),
    CONSTRAINT FK_STOCK_PROCESS_01 FOREIGN KEY (PROCESS_ID)  REFERENCES STOCK_MAPPED_FCT (PROCESS_ID),
    CONSTRAINT FK_STOCK_PROCESS_02 FOREIGN KEY (PARTREQ_OID) REFERENCES STOCK_NEW_FCT (PARTREQ_OID),
    CONSTRAINT FK_STOCK_PROCESS_03 FOREIGN KEY (FOLLOWUP_ID) REFERENCES STOCK_FU_FCT (FOLLOWUP_ID)
);
CREATE INDEX IX_STOCK_PROCESS_FCT_01 ON STOCK_PROCESS_FCT (PARTREQ_OID, PROCESS_TYPE_CD, STEP_CD, STATUS_CD);
CREATE INDEX IX_STOCK_PROCESS_FCT_02 ON STOCK_PROCESS_FCT (PROCESS_ID);
CREATE INDEX IX_STOCK_PROCESS_FCT_03 ON STOCK_PROCESS_FCT (FOLLOWUP_ID);

-- 5. STOCK_FIELD_MAP_MST 재고이체 필드 매핑 마스터
CREATE TABLE STOCK_FIELD_MAP_MST (
    ERP_FIELD_NM         VARCHAR2(50)   NOT NULL,  -- ERP 요청 필드명
    GEMS_FIELD_NM        VARCHAR2(50)   NOT NULL,  -- EMS 원본 필드명 (STOCK_NEW_FCT 컬럼명)
    CREATE_DT            DATE DEFAULT SYSDATE,
    ETL_DT               DATE DEFAULT SYSDATE,
    CONSTRAINT PK_STOCK_FIELD_MAP_MST PRIMARY KEY (ERP_FIELD_NM)
);

-- 6. STOCK_CODE_MAP_MST 재고이체 코드 매핑 마스터
CREATE TABLE STOCK_CODE_MAP_MST (
    GEMS_LOCATION        VARCHAR2(30)   NOT NULL,  -- EMS From 창고 코드 (STOCK_NEW_FCT.LOCATION)
    GEMS_TO_SITEID       VARCHAR2(30)   NOT NULL,  -- EMS To 사업장 코드 (STOCK_NEW_FCT.TO_SITEID)
    ERP_PLANT            VARCHAR2(10)   NOT NULL,  -- ERP 창고 코드
    ERP_SL               VARCHAR2(10)   NOT NULL,  -- ERP 사업장 코드
    REGR_ID              VARCHAR2(30),             -- 등록자 ID
    REG_DTTM             DATE DEFAULT SYSDATE,     -- 등록일시
    MODR_ID              VARCHAR2(30),             -- 수정자 ID
    MOD_DTTM             DATE,                     -- 수정일시
    CONSTRAINT PK_STOCK_CODE_MAP_MST PRIMARY KEY (GEMS_LOCATION, GEMS_TO_SITEID, ERP_PLANT, ERP_SL)
);
-- Agent 는 창고 코드만(From), 사업장 코드만(To) 각각 조회한다.
-- PK 는 4개 컬럼 전체 : 같은 창고/사업장 코드가 여러 행에 나올 수 있다.
-- (PK 인덱스는 GEMS_LOCATION 이 앞이라 From 조회에 쓰이고, To 조회용 인덱스를 추가)
-- 기존 DB 변경 : ALTER TABLE STOCK_CODE_MAP_MST DROP CONSTRAINT PK_STOCK_CODE_MAP_MST;
--               ALTER TABLE STOCK_CODE_MAP_MST MODIFY (ERP_PLANT NOT NULL, ERP_SL NOT NULL);
--               ALTER TABLE STOCK_CODE_MAP_MST ADD CONSTRAINT PK_STOCK_CODE_MAP_MST
--                   PRIMARY KEY (GEMS_LOCATION, GEMS_TO_SITEID, ERP_PLANT, ERP_SL);
CREATE INDEX IX_STOCK_CODE_MAP_MST_01 ON STOCK_CODE_MAP_MST (GEMS_TO_SITEID);

-- 7. STOCK_MSG_MAP_MST 재고이체 메시지 매핑 마스터
CREATE TABLE STOCK_MSG_MAP_MST (
    MSG_TYPE_CD          VARCHAR2(20)   NOT NULL,  -- 메시지 유형
    MSG_CD               VARCHAR2(50)   NOT NULL,  -- 메시지 코드
    MSG_TEXT             VARCHAR2(1000),           -- 메시지 문구
    CREATE_DT            DATE DEFAULT SYSDATE,
    ETL_DT               DATE DEFAULT SYSDATE,
    CONSTRAINT PK_STOCK_MSG_MAP_MST PRIMARY KEY (MSG_TYPE_CD, MSG_CD)
);

-- 시퀀스
CREATE SEQUENCE SEQ_STOCK_PROCESS_ID  START WITH 1 INCREMENT BY 1 NOCACHE;  -- PROCESS_ID
CREATE SEQUENCE SEQ_STOCK_PROCESS_LOG START WITH 1 INCREMENT BY 1 CACHE 20; -- LOG_ID
CREATE SEQUENCE SEQ_STOCK_FOLLOWUP_ID START WITH 1 INCREMENT BY 1 NOCACHE;  -- FOLLOWUP_ID (후속처리)

-- =====================================================================
-- 기준 데이터 예시
-- =====================================================================

-- 반려 메시지 (코드에서 MSG_TYPE_CD='REJECT' 로 조회, 없으면 기본 문구 사용)
INSERT INTO STOCK_MSG_MAP_MST (MSG_TYPE_CD, MSG_CD, MSG_TEXT) VALUES ('REJECT', 'DUPLICATE',   '중복 이체 청구');
INSERT INTO STOCK_MSG_MAP_MST (MSG_TYPE_CD, MSG_CD, MSG_TEXT) VALUES ('REJECT', 'NO_STOCK',    '가용재고 없음');
INSERT INTO STOCK_MSG_MAP_MST (MSG_TYPE_CD, MSG_CD, MSG_TEXT) VALUES ('REJECT', 'INVALID_QTY', '요청수량 오류');
INSERT INTO STOCK_MSG_MAP_MST (MSG_TYPE_CD, MSG_CD, MSG_TEXT) VALUES ('REJECT', 'SHORT_STOCK',  '가용재고 부족 (부분이체 불가)');
-- 외부 IF 실패 반려 : 응답 메시지가 없을 때 사용 (IF-03)
INSERT INTO STOCK_MSG_MAP_MST (MSG_TYPE_CD, MSG_CD, MSG_TEXT) VALUES ('REJECT', 'ERP_FAIL',           'ERP 재고 이체 실패');
INSERT INTO STOCK_MSG_MAP_MST (MSG_TYPE_CD, MSG_CD, MSG_TEXT) VALUES ('REJECT', 'REVERSE_FAIL',       'ERP 재고 역이체 실패');
-- 후속처리 반려 (IF-05)
INSERT INTO STOCK_MSG_MAP_MST (MSG_TYPE_CD, MSG_CD, MSG_TEXT) VALUES ('REJECT', 'ORIGINAL_NOT_FOUND', '원이체 내역 없음');
INSERT INTO STOCK_MSG_MAP_MST (MSG_TYPE_CD, MSG_CD, MSG_TEXT) VALUES ('REJECT', 'MAPPING_FAIL',       '역이체 변환 실패');

-- 필드 매핑 : ERP 필드 <- EMS 원본 필드 (STOCK_NEW_FCT 컬럼명, 또는 Agent 계산 필드 AVAIL_STOCK_QTY)
-- 1:1 매핑 필드만 등록한다.
-- PI_FWER, PI_FLGO, PI_TWER, PI_TLGO 는 STOCK_CODE_MAP_MST 코드로 매핑하므로 여기에 등록하지 않는다.
-- 부분이체는 없다 (가용재고 < 요청수량이면 반려). PI_MENGE 는 요청수량(TRANS_QTY) 그대로 전달한다.
INSERT INTO STOCK_FIELD_MAP_MST (ERP_FIELD_NM, GEMS_FIELD_NM) VALUES ('PI_MATNR', 'ITEMNUM');
INSERT INTO STOCK_FIELD_MAP_MST (ERP_FIELD_NM, GEMS_FIELD_NM) VALUES ('PI_MENGE', 'TRANS_QTY');

-- 코드 매핑 예시
-- INSERT INTO STOCK_CODE_MAP_MST (GEMS_LOCATION, GEMS_TO_SITEID, ERP_PLANT, ERP_SL, REGR_ID, REG_DTTM)
--      VALUES ('WH01', 'SL01', '1000', '1100', 'ADMIN', SYSDATE);

COMMIT;
