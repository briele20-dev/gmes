# 재고이체 구매 Agent 소스코드 설명

EMS(Equipment Management System)와 ERP를 연동하는 재고이체 구매 Agent의 예제 코드 설명입니다.

- 환경: Spring, Oracle, MyBatis
- 패키지: `pur.transfer`
- DTO 클래스 없이 `Map<String, Object>`로 데이터를 주고받습니다.
- 재고수량 필드는 `Number` 타입으로 받아 `BigDecimal`로 계산합니다.

> 빌드 설정이 없는 상태에서 작성한 예제라서 컴파일과 실행은 확인하지 않았습니다.

---

## 1. 파일 구성

| 파일 | 역할 |
|---|---|
| `src/main/java/.../transfer/TransferConst.java` | 테이블 컬럼명(Map 키), 처리유형·단계·상태 코드값 |
| `src/main/java/.../transfer/TransferIfClient.java` | EMS(1~5번 IF), ERP(6번 IF) 호출 클라이언트 |
| `src/main/java/.../transfer/TransferRepository.java` | DB 접근 (MyBatis `SqlSession`) |
| `src/main/java/.../transfer/TransferAgentService.java` | 메인 프로세스 `runTransferProcess()` |
| `src/main/java/.../transfer/TransferAgentController.java` | 수동 실행용 REST 엔드포인트 |
| `src/main/resources/sqlmap/bp/pur/transfer/transfer-agent.xml` | MyBatis SQL 매퍼 |
| `src/main/resources/db/STOCK_TRANSFER_DDL.sql` | 테이블 7개, 시퀀스 3개, PK/FK, 기준 데이터 예시 |
| `src/main/resources/config/transfer-if.properties` | EMS/ERP URL, ERP 기본값 설정 |

---

## 2. 인터페이스(IF) 목록

| 번호 | IF | 방향 | 메서드 | 보내는 값 |
|---|---|---|---|---|
| 1 | 재고 이체 청구목록 조회 | Agent → EMS | `getTransferRequestList()` | 없음 |
| 2 | To Bin 변경 및 이체승인 | Agent → EMS | `approveTransfer()` | PARTREQ_OID, TO_BIN |
| 3 | 이체 반려 요청 | Agent → EMS | `rejectTransfer()` | PARTREQ_OID, REJECT_REASON |
| 4 | To Bin 원복 요청 | Agent → EMS | `restoreToBin()` | PARTREQ_OID |
| 5 | 후속처리(반품, 택배 0건) 대상 조회 | Agent → EMS | `getFollowUpTargets()` | 조회 조건 Map |
| 6 | 이체요청 정보 전달 | Agent → ERP | `sendTransferToErp()` | PI_* 필드 Map |

- `RestTemplate`으로 JSON을 주고받습니다. 연결 타임아웃은 5초, 응답 타임아웃은 30초입니다.
- 1번과 5번 IF 응답은 배열(`[...]`)로 오든 `{"list"|"data"|"result": [...]}` 형태로 오든 모두 List로 바꿉니다.
- URL은 `transfer-if.properties`에서 읽어 오므로 환경별로 설정만 바꾸면 됩니다.

---

## 3. 테이블

| 테이블 | 설명 | 키 |
|---|---|---|
| `STOCK_NEW_FCT` | 재고이체 신규 팩트. 1번 IF 응답을 그대로 적재 | PARTREQ_OID |
| `STOCK_FU_FCT` | 재고이체 후속 팩트. 반품, 택배 0건 후속처리 (5번 IF 응답) | FOLLOWUP_ID |
| `STOCK_MAPPED_FCT` | ERP 변환 데이터(처리 단위 헤더). 6번 IF로 보내는 PI_* 필드 | PROCESS_ID |
| `STOCK_PROCESS_FCT` | 단계별 상태 이력 | LOG_ID |
| `STOCK_FIELD_MAP_MST` | ERP 필드 ← EMS 필드 매핑 | ERP_FIELD_NM |
| `STOCK_CODE_MAP_MST` | (EMS From 창고, EMS To 사업장) → (ERP 창고, ERP 사업장) | GEMS_LOCATION, GEMS_TO_SITEID |
| `STOCK_MSG_MAP_MST` | 반려 메시지 문구 | MSG_TYPE_CD, MSG_CD |

**키 관계**

| 자식 컬럼 | → 부모 컬럼 |
|---|---|
| `STOCK_FU_FCT.PARTREQ_OID` | `STOCK_NEW_FCT.PARTREQ_OID` |
| `STOCK_MAPPED_FCT.PARTREQ_OID` | `STOCK_NEW_FCT.PARTREQ_OID` |
| `STOCK_MAPPED_FCT.FOLLOWUP_ID` | `STOCK_FU_FCT.FOLLOWUP_ID` |
| `STOCK_PROCESS_FCT.PROCESS_ID` | `STOCK_MAPPED_FCT.PROCESS_ID` |
| `STOCK_PROCESS_FCT.PARTREQ_OID` | `STOCK_NEW_FCT.PARTREQ_OID` |
| `STOCK_PROCESS_FCT.FOLLOWUP_ID` | `STOCK_FU_FCT.FOLLOWUP_ID` |

- FK 때문에 입력 순서는 `STOCK_NEW_FCT` → `STOCK_MAPPED_FCT` 헤더 → `STOCK_PROCESS_FCT` 입니다.
- `STOCK_MAPPED_FCT`는 처리(PROCESS_ID)를 시작할 때 헤더 행(PROCESS_ID, PARTREQ_OID)을 먼저 만들고, ERP_MAPPING 단계에서 PI_* 컬럼을 채웁니다.
- `STOCK_MAPPED_FCT`의 컬럼 순서는 PROCESS_ID, PARTREQ_OID, FOLLOWUP_ID, PROCESS_TYPE_CD, PI_* 입니다.
- `STOCK_CODE_MAP_MST`는 CREATE_DT/ETL_DT 대신 REGR_ID, REG_DTTM, MODR_ID, MOD_DTTM 을 씁니다(마스터 등록자와 수정자 관리용, Agent는 읽기만 합니다).
- 1번 IF 응답 필드는 `STOCK_NEW_FCT` 컬럼과 같습니다(`PROCESS_TYPE_CD`는 Agent가 `NEW_TRANSFER`로 채웁니다).

**채번**
- `PROCESS_ID`: `TRF` + `YYYYMMDD` + 10자리 순번 (`SEQ_STOCK_PROCESS_ID`)
- `LOG_ID`: `SEQ_STOCK_PROCESS_LOG`
- `FOLLOWUP_ID`: `SEQ_STOCK_FOLLOWUP_ID` (후속처리 구현 시 사용)

---

## 4. 코드 정의 (STOCK_PROCESS_FCT)

**PROCESS_TYPE_CD 처리유형**

| 코드 | 의미 |
|---|---|
| NEW_TRANSFER | 신규이체 (`runTransferProcess`에서 사용) |
| RETURN | 반품 |
| ZERO_DELIVERY | 택배 0개 수량 |

**STEP_CD 처리단계**

| 코드 | 의미 |
|---|---|
| INTAKE | 원본 FCT 적재 |
| STOCK_MAPPING | 가용재고 확인 |
| ERP_MAPPING | ERP 변환 및 FCT 적재 |
| ERP_TRANSFER | ERP 이체, 역이체 |
| GEMS_APPROVAL | EMS To Bin 변경 및 이체승인 |
| ORIGINAL_TRANSFER_CHECK | 후속 건 발생 시 원이체 존재여부 확인 |
| GEMS_RESTORE | EMS To Bin 원복 |
| GEMS_REJECT | EMS 반려 |

**STATUS_CD 처리상태**

| 코드 | 의미 |
|---|---|
| RECEIVED | 접수 |
| IN_PROGRESS | 처리중 |
| SUCCESS | 성공 |
| REJECTED | 반려 |
| ERROR | 기술오류 |
| UNKNOWN | 결과 미확인 |

---

## 5. 메인 프로세스 `runTransferProcess()`

### 5.1 전체 흐름

1. 1번 IF로 청구목록을 조회합니다.
2. 응답이 없으면 `NO_DATA`를 반환하고 종료합니다.
3. 필드 매핑 마스터(`STOCK_FIELD_MAP_MST`)는 실행할 때 한 번만 조회합니다.
4. 목록을 한 건씩 처리합니다. 한 건에서 오류가 나도 다음 건은 계속 처리합니다.
5. 처리 건수 요약을 반환합니다.

| 요약 키 | 의미 |
|---|---|
| TOTAL | 수신 건수 |
| FULL | 전량이체 완료 |
| RESUME | EMS 승인 재시도 성공 |
| REJECT | 반려 완료 |
| DUPLICATE | 중복으로 반려 |
| HOLD | ERP 결과 미확인 이력이 있어 보류 |
| SKIP | 같은 응답 안의 중복이라 건너뜀 |
| ERROR / UNKNOWN | 기술오류 / 결과 미확인 |

### 5.2 중복·재처리 판단

건마다 먼저 `STOCK_PROCESS_FCT`의 이전 처리 이력(`selectPriorState`)을 확인합니다.

| 이전 처리 이력 | 처리 | 결과 |
|---|---|---|
| 같은 응답 안에 같은 PARTREQ_OID가 또 있음 | 건너뜀. 반려를 보내면 정상인 앞 건까지 반려될 수 있기 때문 | SKIP |
| EMS 승인 성공, 또는 반려 이력 있음(기술오류 제외) | 중복 반려 (`GEMS_REJECT`) | DUPLICATE |
| ERP 이체가 IN_PROGRESS 또는 UNKNOWN | 이중 이체 위험이 있어 자동처리 보류, 수동 확인 필요 | HOLD |
| ERP 이체 성공, EMS 승인만 미완료 | 같은 PROCESS_ID로 `GEMS_APPROVAL`만 재시도 | RESUME |
| 이력 없음, 또는 ERP 이체 전 단계에서 오류 | 새 PROCESS_ID로 처음부터 처리 | FULL / REJECT |

### 5.3 신규 처리 단계 (`processNew`)

```
INTAKE          STOCK_NEW_FCT 적재 (MERGE) + STOCK_MAPPED_FCT 헤더 생성   SUCCESS / ERROR
  ↓
(기반려 확인)    TRANS_REJT_REASON 값 있음 → GEMS_REJECT
  ↓
STOCK_MAPPING   가용재고 = 총재고 - 라인재고
                요청수량 <= 0          → REJECTED → GEMS_REJECT (요청수량 오류)
                가용재고 <= 0          → REJECTED → GEMS_REJECT (가용재고 없음)
                가용재고 >= 요청수량   → 전량이체 (이체수량 = 요청수량)
                가용재고 < 요청수량    → REJECTED → GEMS_REJECT (가용재고 부족, 부분이체 없음)
  ↓
ERP_MAPPING     필드 매핑 + 코드 매핑 → STOCK_MAPPED_FCT 의 PI_* 갱신   SUCCESS / ERROR
  ↓
ERP_TRANSFER    6번 IF: ERP 이체정보 전달                   SUCCESS / ERROR / UNKNOWN
  ↓
GEMS_APPROVAL   2번 IF: EMS To Bin 변경 및 이체승인          SUCCESS / ERROR / UNKNOWN
```

- INTAKE에서 `STOCK_NEW_FCT` 적재나 헤더 생성이 실패하면 `recordIntakeError`가 `INTAKE / ERROR` 이력을 남깁니다. 오류 내용은 `RESULT_MSG`에 들어갑니다.
  - `STOCK_PROCESS_FCT`는 FK 때문에 부모 행이 있어야 하므로, 먼저 키 컬럼(PARTREQ_OID, PROCESS_TYPE_CD)만으로 `STOCK_NEW_FCT` 행을 만들고(이미 있으면 그대로) `STOCK_MAPPED_FCT` 헤더를 만든 뒤 이력을 기록합니다.
  - 값 길이·형식 오류처럼 원본 데이터 때문에 실패한 경우는 키만으로 적재할 수 있어 이력이 남습니다. DB 장애처럼 이것마저 실패하면 로그(`INTAKE 실패 이력 기록 불가`)에만 남습니다.
  - INTAKE ERROR는 중복·보류 판단에 쓰이지 않으므로, 다음 실행 때 같은 건을 신규로 다시 처리합니다. 이때 `STOCK_NEW_FCT` 행은 전체 값으로 갱신됩니다.
- STOCK_MAPPING 단계의 RESULT_MSG에는 총재고, 라인재고, 가용재고, 요청수량, 이체수량, 이체유형이 남습니다.
- ERP_TRANSFER가 ERROR이면 다음 실행 때 새로 재처리하고, UNKNOWN이면 수동 확인 전까지 보류합니다.
- GEMS_APPROVAL이 실패하면 ERP 이체는 이미 끝난 상태이므로, 다음 실행 때 승인만 재시도합니다.

### 5.4 ERP 변환 (`buildErpMapped`)

1. **필드 매핑 (1:1)**: `STOCK_FIELD_MAP_MST`의 행마다 `ERP 필드 = 원천값[EMS 필드]`로 채웁니다. 현재 기준 데이터는 `PI_MATNR` ← `ITEMNUM`(자재코드), `PI_MENGE` ← `TRANS_QTY`(요청수량) 두 건입니다. 원천값에는 원본 필드 외에 Agent가 계산한 `TRANSFER_QTY`, `AVAIL_STOCK_QTY`, `TRANSFER_TYPE`도 들어 있습니다.
2. **코드 매핑**: 1:1 매핑이 아닌 4개 필드는 `STOCK_CODE_MAP_MST`로 채웁니다. 창고와 사업장을 각각 따로 조회합니다.

   | ERP 필드 | 조회 키 | 가져오는 값 |
   |---|---|---|
   | `PI_FWER` | `LOCATION`(창고 코드) = `GEMS_LOCATION` | `ERP_PLANT` |
   | `PI_FLGO` | `LOCATION`(창고 코드) = `GEMS_LOCATION` (같은 행) | `ERP_SL` |
   | `PI_TWER` | `TO_SITEID`(To 사업장 코드) = `GEMS_TO_SITEID` | `ERP_PLANT` |
   | `PI_TLGO` | `TO_SITEID`(To 사업장 코드) = `GEMS_TO_SITEID` (같은 행) | `ERP_SL` |

   조회 결과(중복 제거)가 정확히 1건이 아니면 ERP_MAPPING ERROR입니다. 키 값이 비었거나, 매핑이 없거나, 같은 코드에 ERP 값이 둘 이상이면 모두 해당합니다. 코드 매핑은 필드 매핑 뒤에 하므로 같은 필드가 `STOCK_FIELD_MAP_MST`에 있어도 코드 매핑 값이 우선합니다.
3. **이체수량**: `PI_MENGE`는 항상 확정 이체수량으로 덮어씁니다.
4. **기본값**: `PI_BWTAR`, `PI_EKGRP`, `PI_EKORG`, `PI_ZZPURCHASER_ID`가 비어 있으면 properties 기본값을 씁니다.
5. **필수값 확인**: `PI_FWER`, `PI_FLGO`, `PI_TWER`, `PI_TLGO`, `PI_MATNR`, `PI_MENGE` 중 하나라도 비어 있으면 ERROR입니다.

ERP에는 `ERP_REQUEST_FIELDS`에 정의한 `PARTREQ_OID`와 PI_* 필드 10개만 보냅니다. (필수값 확인 대상은 기존 PI_* 6개 그대로입니다.)

### 5.5 외부 IF 단계 실행과 상태 이력 (`runExternalStep`)

외부 IF를 호출하는 단계(ERP_TRANSFER, GEMS_APPROVAL, GEMS_REJECT)는 같은 방식으로 기록합니다.

1. 호출 전에 `IN_PROGRESS` 이력을 등록합니다.
2. IF를 호출합니다.
3. 결과에 따라 같은 LOG_ID 행의 상태를 갱신합니다.

| 결과 | 상태 |
|---|---|
| HTTP 2xx, RESULT_CD가 성공 코드(S, SUCCESS, 0000, 200)이거나 없음 | SUCCESS |
| RESULT_CD가 실패 코드, HTTP 4xx/5xx, 연결 실패 | ERROR |
| 요청 후 응답 대기 중 타임아웃 (상대 시스템 처리 여부를 모름) | UNKNOWN |

- 응답의 `RESULT_CD`, `RESULT_MSG`를 이력에 저장합니다.
- 반려 단계에서는 EMS로 보낸 반려사유를 `GEMS_REQ_REASON`에 저장합니다.
- 상태 갱신 자체가 실패하면 `IN_PROGRESS`가 남습니다. ERP_TRANSFER라면 다음 실행 때 보류 대상이 되므로 이중 이체를 막을 수 있습니다.

### 5.6 반려 메시지

반려사유 문구는 `STOCK_MSG_MAP_MST`에서 `MSG_TYPE_CD = 'REJECT'`로 조회합니다. 마스터에 없거나 조회가 실패하면 코드에 정의한 기본 문구를 씁니다.

| MSG_CD | 기본 문구 |
|---|---|
| DUPLICATE | 중복 이체 청구 |
| NO_STOCK | 가용재고 없음 |
| INVALID_QTY | 요청수량 오류 |
| SHORT_STOCK | 가용재고 부족 (부분이체 불가) |

기반려 건은 EMS가 보낸 `TRANS_REJT_REASON`을 그대로 반려사유로 씁니다.

### 5.7 숫자 처리

- `STOCK_NEW_FCT`의 Number 컬럼(`NEW_NUMBER_FIELDS`: CURBAL, REQUEST_CURBAL, LINE_INV, LASTCODE, TRANS_QTY, TRANS_COST)은 적재 전에 `BigDecimal`로 정규화합니다. 값이 없으면 null을 그대로 둡니다.
- 계산할 때 null이나 빈 값은 0으로 봅니다. `"1,000"`처럼 쉼표가 있는 문자열도 처리합니다.
- `double`로 계산하면 소수점 오차가 생길 수 있어 `BigDecimal`을 씁니다.

### 5.8 트랜잭션

외부 IF 호출이 섞여 있어서 `@Transactional`로 묶지 않습니다. 하나로 묶으면 DB는 롤백되는데 EMS/ERP에는 이미 반영되어 데이터가 어긋날 수 있습니다. 그리고 `IN_PROGRESS` 이력이 외부 호출 전에 바로 커밋되어야 결과 미확인 건을 추적할 수 있습니다.

---

## 6. SQL 매퍼 (`transfer-agent.xml`)

| SQL ID | 설명 |
|---|---|
| `selectNextProcessId` | PROCESS_ID 채번 |
| `mergeStockNew` | 신규 팩트 적재. 이미 있으면 최신 EMS 값으로 갱신 |
| `mergeStockNewKeyOnly` | INTAKE 실패 시 키 컬럼만으로 부모 행 생성 (이미 있으면 변경 없음) |
| `insertStockMapped` / `updateStockMapped` | 처리 헤더 생성(INTAKE) / ERP 변환 데이터(PI_*) 갱신(ERP_MAPPING) |
| `selectStockMappedByProcessId` | ERP 변환 데이터 조회 (승인 재시도용) |
| `insertStockProcess` | 상태 이력 등록. `selectKey`로 LOG_ID 채번 |
| `updateStockProcess` | 상태 이력 결과 갱신 |
| `selectPriorState` | 중복·재처리 판단용 이전 이력 요약 |
| `selectFieldMapList` / `selectMessage` | 필드 매핑, 메시지 마스터 조회 |
| `selectCodeMapByLocation` / `selectCodeMapBySiteid` | 코드 매핑 조회 (From 창고 코드 / To 사업장 코드 각각) |

Oracle은 null 값을 바인딩할 때 타입을 지정하지 않으면 오류가 날 수 있어서 모든 파라미터에 `jdbcType`을 지정했습니다.

---

## 7. 실행 방법

| URL | 설명 |
|---|---|
| `POST /bp/pur/transfer/run` | 이체 프로세스 1회 실행 |
| `POST /bp/pur/transfer/follow-up` | 5번 IF: 반품/택배 0건 대상 조회 |

정기 실행이 필요하면 `@Scheduled` 메서드에서 `TransferAgentService.runTransferProcess()`를 호출하면 됩니다.

---

### 7.1 [임시] 1번 IF 연동 전 테스트

EMS 1번 IF가 연동되기 전에는 `STOCK_NEW_FCT_EMS` 테이블을 EMS 응답 대신 사용합니다.

1. `db/TEST_STOCK_NEW_FCT_EMS.sql`을 실행합니다. 이 스크립트는 다음을 합니다.
   - `STOCK_NEW_FCT`와 같은 구조로 `STOCK_NEW_FCT_EMS`를 만듭니다(PK 없음).
   - 테스트용 코드 매핑(`WH01`/`SL01` → `1000`/`1100`)을 넣습니다.
   - 테스트 케이스 6행을 넣습니다.
2. `transfer-if.properties`에 `transfer.test.request-list-source=DB`를 설정합니다. 값이 없거나 `IF`이면 원래대로 1번 IF를 호출합니다.
3. `POST /bp/pur/transfer/run`으로 실행한 뒤 `STOCK_PROCESS_FCT`에서 결과를 확인합니다.

| 테스트 건 | 조건 | 기대 결과 |
|---|---|---|
| TEST-001 | 가용 80 ≥ 요청 50 | 전량이체 (FULL) |
| TEST-002 | 가용 20 < 요청 50 | 반려 (SHORT_STOCK, 부분이체 없음) |
| TEST-003 | 가용 0 | 반려 (가용재고 없음) |
| TEST-004 | TRANS_REJT_REASON 있음 | 반려 (기반려) |
| TEST-005 | 요청수량 0 | 반려 (요청수량 오류) |
| TEST-001 (2번째 행) | 같은 목록 안의 중복 | 건너뜀 (SKIP) |

- 1번 IF만 테이블로 대체합니다. 2·3·6번 IF는 실제 EMS/ERP URL로 호출하므로, 연결할 수 없으면 해당 단계가 `ERROR`로 기록됩니다.
- 다시 테스트하려면 스크립트 하단의 초기화 DELETE 문으로 `TEST-%` 건의 처리 결과를 지웁니다. 지우지 않으면 이전 이력 때문에 중복·보류·승인 재시도로 분기됩니다.
- 임시 코드는 모두 `[TEMP]` 주석으로 표시했습니다. EMS 연동이 끝나면 테이블, SQL(`selectTestEmsRequestList`), Repository 메서드, Service 분기, properties 설정을 삭제합니다.

---

## 8. 확인이 필요한 가정 사항

- **1번 IF 응답 필드명**: `STOCK_NEW_FCT` 컬럼명과 같다고 가정했습니다.
- **코드 매핑 방식**: 창고 코드(`LOCATION`)와 To 사업장 코드(`TO_SITEID`)를 각각 `STOCK_CODE_MAP_MST`에서 따로 조회해 ERP_PLANT, ERP_SL을 가져옵니다. 한 코드에 ERP 값이 여러 개면 모호하므로 ERROR로 처리합니다.
- **ERP 응답 키와 성공 코드**: `RESULT_CD`, `RESULT_MSG`가 온다고 가정했습니다.
- **ERP 필드명**: `PI_MATNR`, `PI_TLGO`로 정정했습니다. 이전 정의의 `PI_MANTR`, `PL_TLGO`는 오타로 보고 모두 바꿨습니다. 실제 ERP 규격과 다르면 알려주세요.
- **부분이체 없음**: 전량 이체만 처리합니다. 가용재고가 요청수량보다 적으면 반려합니다. `PI_MENGE`는 요청수량(`TRANS_QTY`)을 그대로 보냅니다.
- **코드 매핑 PK**: `STOCK_CODE_MAP_MST`의 PK는 (`GEMS_LOCATION`, `GEMS_TO_SITEID`, `ERP_PLANT`, `ERP_SL`)입니다. 같은 코드가 여러 행에 있어도 ERP 값이 같으면 1건으로 보고, 값이 다르면 ERROR입니다.
- **기승인 건 중복 반려**: 승인 완료된 건이 다시 들어오면 반려를 보냅니다. EMS가 같은 OID의 승인을 취소하는지 확인이 필요합니다.
- **날짜 필드 형식**: `TRANS_REQ_DT`, `TRANS_DT`, `MAXREC_DT`, `TRANS_COMP_DT`, `YE_DELIVERY_DT`는 형식을 몰라 문자열(VARCHAR2(20))로 저장합니다.
- **To 사업장 코드 매핑 키**: `STOCK_NEW_FCT.TO_SITEID`(코드)로 `STOCK_CODE_MAP_MST.GEMS_TO_SITEID`를 조회합니다. `TO_SITEID_NM`(이름)은 조회에 쓰지 않습니다.
- **PROCESS_TYPE_CD**: `STOCK_NEW_FCT`에는 EMS 응답값 대신 Agent가 `NEW_TRANSFER`를 채웁니다.
- **STOCK_PROCESS_FCT.PROCESS_ID FK**: `STOCK_MAPPED_FCT.PROCESS_ID`를 참조하는 것으로 해석했습니다. 그래서 헤더 행을 이력보다 먼저 만듭니다.
- **FOLLOWUP_ID 채번**: 후속처리 구현 때 쓸 시퀀스(`SEQ_STOCK_FOLLOWUP_ID`)만 만들어 두었습니다. EMS가 키를 주는 경우라면 시퀀스는 필요 없습니다.
- **STOCK_NEW_FCT 변경으로 빠진 컬럼**: `DELIVERY_QTY`, `RETURN_QTY`는 `STOCK_FU_FCT`(`YE_DELIVERYQTY`, `YE_RTNQTY`)로 옮겼습니다.

## 9. 미구현 범위

후속처리 흐름(PROCESS_TYPE_CD가 RETURN, ZERO_DELIVERY인 건)은 아직 구현하지 않았습니다. 5번 IF 조회 메서드와 `STOCK_FU_FCT` 테이블, 컬럼 상수(`TransferConst`)만 있고, 5번 IF 응답을 `STOCK_FU_FCT`에 적재하는 SQL과 Repository 메서드는 없습니다.

- `ORIGINAL_TRANSFER_CHECK`: 원이체 존재여부 확인
- `ERP_TRANSFER`: ERP 역이체
- `GEMS_RESTORE`: EMS To Bin 원복 (4번 IF)
