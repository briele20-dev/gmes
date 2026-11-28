-- =====================================================================
-- 재고이체 Agent 테이블 (Oracle)
-- 컬럼 길이/타입은 예시. EMS/ERP 실제 규격에 맞게 조정.
-- =====================================================================

-- 1. STOCK_RAW_FCT 재고이체 원본 테이블
CREATE TABLE STOCK_RAW_FCT (
    PARTREQ_OID          VARCHAR2(50)   NOT NULL,  -- EMS 식별키
    FROM_PLANT           VARCHAR2(30),             -- 창고
    MATERIAL_CD          VARCHAR2(50),             -- 자재코드
    MATERIAL_NM          VARCHAR2(300),            -- 품명
    MATERIAL_SPEC        VARCHAR2(500),            -- 규격
    TOTAL_STOCK_QTY      NUMBER(18,3),             -- 총 재고
    REQ_DIV_STOCK_QTY    NUMBER(18,3),             -- 현 재고
    LINE_STOCK_QTY       NUMBER(18,3),             -- 라인 재고
    FROM_BIN             VARCHAR2(50),             -- BINNUM
    FROM_SHELF_CD        VARCHAR2(50),             -- 선반코드
    UNIT_PRICE           NUMBER(18,4),             -- 단가
    GEMS_STATUS          VARCHAR2(30),             -- 이체상태
    TRANSFER_REQ_AT      VARCHAR2(20),             -- 이체요청시간 (EMS 원문)
    TO_SL                VARCHAR2(30),             -- To 사업장
    TO_LINE              VARCHAR2(50),             -- 이체라인
    TO_PROCESS           VARCHAR2(50),             -- 이체공정
    TO_PLANT             VARCHAR2(30),             -- 이체창고
    TRANSFER_REQ_QTY     NUMBER(18,3),             -- 요청수량
    TO_BIN               VARCHAR2(50),             -- To Bin
    TO_BASKET            VARCHAR2(50),             -- To Basket
    TRANSFER_UNIT_PRICE  NUMBER(18,4),             -- 이체단가
    LAST_RECEIPT_YMD     VARCHAR2(8),              -- 최종입고일 (YYYYMMDD)
    REQ_NO               VARCHAR2(50),             -- 청구번호
    WO_NO                VARCHAR2(50),             -- WO 번호
    TRANSFER_REQ_NM      VARCHAR2(100),            -- 이체요청자
    GEMS_REJECT_REASON   VARCHAR2(1000),           -- 반려사유
    TRANSFER_COMP_AT     VARCHAR2(20),             -- 이체완료시간 (EMS 원문)
    DELIVERY_QTY         NUMBER(18,3),             -- 택배수량
    RETURN_QTY           NUMBER(18,3),             -- 반품수량
    CREATE_DT            DATE DEFAULT SYSDATE,     -- 최초 생성일시
    ETL_DT               DATE DEFAULT SYSDATE,     -- 최종 적재일시
    CONSTRAINT PK_STOCK_RAW_FCT PRIMARY KEY (PARTREQ_OID)
);

-- 2. STOCK_MAPPED_FCT 재고이체 변환 테이블
CREATE TABLE STOCK_MAPPED_FCT (
    PROCESS_ID           VARCHAR2(30)   NOT NULL,  -- 처리 ID
    PARTREQ_OID          VARCHAR2(50)   NOT NULL,  -- EMS 식별키
    PI_FWER              VARCHAR2(10),             -- From Plant
    PI_FLGO              VARCHAR2(10),             -- From Storage Location
    PI_TWER              VARCHAR2(10),             -- To Plant
    PL_TLGO              VARCHAR2(10),             -- To Storage Location
    PI_MANTR             VARCHAR2(40),             -- Material Number
    PI_MENGE             NUMBER(18,3),             -- Purchase Order Quantity
    PI_BWTAR             VARCHAR2(10),             -- Valuation Type
    PI_EKGRP             VARCHAR2(10),             -- Purchase Group
    PI_EKORG             VARCHAR2(10),             -- Purchasing Organization
    PI_ZZPURCHASER_ID    VARCHAR2(30),             -- Purchaser
    CREATE_DT            DATE DEFAULT SYSDATE,
    ETL_DT               DATE DEFAULT SYSDATE,
    CONSTRAINT PK_STOCK_MAPPED_FCT PRIMARY KEY (PROCESS_ID)
);
CREATE INDEX IX_STOCK_MAPPED_FCT_01 ON STOCK_MAPPED_FCT (PARTREQ_OID);

-- 3. STOCK_PROCESS_FCT 재고이체 상태 이력 테이블
CREATE TABLE STOCK_PROCESS_FCT (
    LOG_ID               NUMBER(18)     NOT NULL,  -- 상태이력 ID
    PROCESS_ID           VARCHAR2(30)   NOT NULL,  -- 처리 ID
    PARTREQ_OID          VARCHAR2(50)   NOT NULL,  -- EMS 식별키
    PROCESS_TYPE_CD      VARCHAR2(20)   NOT NULL,  -- NEW_TRANSFER / RETURN / ZERO_DELIVERY
    STEP_CD              VARCHAR2(30)   NOT NULL,  -- INTAKE / STOCK_MAPPING / ERP_MAPPING / ERP_TRANSFER / GEMS_APPROVAL
                                                   -- ORIGINAL_TRANSFER_CHECK / GEMS_RESTORE / GEMS_REJECT
    STATUS_CD            VARCHAR2(20)   NOT NULL,  -- RECEIVED / IN_PROGRESS / SUCCESS / REJECTED / ERROR / UNKNOWN
    PE_EXPPURCHASEORDER  VARCHAR2(30),             -- ERP PO 번호
    RESULT_CD            VARCHAR2(50),             -- 외부 응답코드
    RESULT_MSG           VARCHAR2(4000),           -- 외부 응답메시지
    GEMS_REQ_REASON      VARCHAR2(4000),           -- EMS 전송 반려사유
    CREATE_DT            DATE DEFAULT SYSDATE,
    ETL_DT               DATE DEFAULT SYSDATE,
    CONSTRAINT PK_STOCK_PROCESS_FCT PRIMARY KEY (LOG_ID)
);
CREATE INDEX IX_STOCK_PROCESS_FCT_01 ON STOCK_PROCESS_FCT (PARTREQ_OID, PROCESS_TYPE_CD, STEP_CD, STATUS_CD);
CREATE INDEX IX_STOCK_PROCESS_FCT_02 ON STOCK_PROCESS_FCT (PROCESS_ID);

-- 4. STOCK_FIELD_MAP_MST 재고이체 필드 매핑 마스터
CREATE TABLE STOCK_FIELD_MAP_MST (
    ERP_FIELD_NM         VARCHAR2(50)   NOT NULL,  -- ERP 요청 필드명
    GEMS_FIELD_NM        VARCHAR2(50)   NOT NULL,  -- EMS 원본 필드명
    CREATE_DT            DATE DEFAULT SYSDATE,
    ETL_DT               DATE DEFAULT SYSDATE,
    CONSTRAINT PK_STOCK_FIELD_MAP_MST PRIMARY KEY (ERP_FIELD_NM)
);

-- 5. STOCK_CODE_MAP_MST 재고이체 코드 매핑 마스터
CREATE TABLE STOCK_CODE_MAP_MST (
    GEMS_FROM_PLANT_CD   VARCHAR2(30)   NOT NULL,  -- EMS From 창고 코드
    GEMS_TO_SL_CD        VARCHAR2(30)   NOT NULL,  -- EMS To 사업장 코드
    ERP_PLANT            VARCHAR2(10),             -- ERP 창고 코드
    ERP_SL               VARCHAR2(10),             -- ERP 사업장 코드
    CREATE_DT            DATE DEFAULT SYSDATE,
    ETL_DT               DATE DEFAULT SYSDATE,
    CONSTRAINT PK_STOCK_CODE_MAP_MST PRIMARY KEY (GEMS_FROM_PLANT_CD, GEMS_TO_SL_CD)
);

-- 6. STOCK_MSG_MAP_MST 재고이체 메시지 매핑 마스터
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

-- =====================================================================
-- 기준 데이터 예시
-- =====================================================================

-- 반려 메시지 (코드에서 MSG_TYPE_CD='REJECT' 로 조회, 없으면 기본 문구 사용)
INSERT INTO STOCK_MSG_MAP_MST (MSG_TYPE_CD, MSG_CD, MSG_TEXT) VALUES ('REJECT', 'DUPLICATE',   '중복 이체 청구');
INSERT INTO STOCK_MSG_MAP_MST (MSG_TYPE_CD, MSG_CD, MSG_TEXT) VALUES ('REJECT', 'NO_STOCK',    '가용재고 없음');
INSERT INTO STOCK_MSG_MAP_MST (MSG_TYPE_CD, MSG_CD, MSG_TEXT) VALUES ('REJECT', 'INVALID_QTY', '요청수량 오류');

-- 필드 매핑 : ERP 필드 <- EMS 원본 필드 (또는 Agent 계산 필드 TRANSFER_QTY / AVAIL_STOCK_QTY / TRANSFER_TYPE)
-- PI_FWER, PL_TLGO 는 코드 매핑 마스터 값으로, PI_MENGE 는 확정 이체수량으로 항상 덮어쓴다.
INSERT INTO STOCK_FIELD_MAP_MST (ERP_FIELD_NM, GEMS_FIELD_NM) VALUES ('PI_MANTR', 'MATERIAL_CD');
INSERT INTO STOCK_FIELD_MAP_MST (ERP_FIELD_NM, GEMS_FIELD_NM) VALUES ('PI_TWER',  'TO_PLANT');
INSERT INTO STOCK_FIELD_MAP_MST (ERP_FIELD_NM, GEMS_FIELD_NM) VALUES ('PI_FLGO',  'FROM_BIN');
INSERT INTO STOCK_FIELD_MAP_MST (ERP_FIELD_NM, GEMS_FIELD_NM) VALUES ('PI_MENGE', 'TRANSFER_QTY');

-- 코드 매핑 예시
-- INSERT INTO STOCK_CODE_MAP_MST (GEMS_FROM_PLANT_CD, GEMS_TO_SL_CD, ERP_PLANT, ERP_SL) VALUES ('WH01', 'SL01', '1000', '1100');

COMMIT;
