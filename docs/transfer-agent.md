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
| `src/main/java/.../transfer/TransferIfClient.java` | EMS(1~6번 IF), ERP(7번 IF) 호출 클라이언트 |
| `src/main/java/.../transfer/TransferRepository.java` | DB 접근 (MyBatis `SqlSession`) |
| `src/main/java/.../transfer/TransferService.java` | 신규이체 프로세스 `runTransferProcess()` |
| `src/main/java/.../transfer/TransferManualService.java` | 챗봇 이체요청 API 처리 (수신 / 실행 분기, 건별 분류, 응답 조립, 비동기 실행) |
| `src/main/java/.../transfer/TransferFollowUpService.java` | 후속처리(반품, 택배 0건) 프로세스 `runFollowUpProcess()` |
| `src/main/java/.../transfer/TransferStepSupport.java` | 두 프로세스 공통: 외부 IF 단계 실행, 상태 이력, 반려 규칙, To Bin 요청 구성 |
| `src/main/java/.../transfer/TransferLockSupport.java` | 프로세스 실행 락(`STOCK_AGENT_LOCK`) 선점, 연장, 해제 |
| `src/main/java/.../transfer/TransferUtils.java` | Map 값 변환 유틸 |
| `src/main/java/.../transfer/TransferScheduler.java` | 후속처리 1분 주기 실행 |
| `src/main/java/.../transfer/TransferController.java` | 수동 실행용 REST 엔드포인트 |
| `src/main/resources/sqlmap/bp/pur/transfer/transfer-agent.xml` | MyBatis SQL 매퍼 |
| `src/main/resources/db/STOCK_TRANSFER_DDL.sql` | 테이블 8개, 시퀀스 3개, PK/FK, 기준 데이터 예시 |
| `src/main/resources/config/transfer-if.properties` | EMS/ERP URL, ERP 기본값 설정 |
| `build.gradle`, `settings.gradle`, `gradlew`, `gradle/wrapper/*` | Gradle 빌드 설정 (Spring Boot 3.2, Java 17, MyBatis, Oracle ojdbc8) |

---

## 2. 인터페이스(IF) 목록

| 번호 | IF | 방향 | 호출 시점 | 메서드 | 보내는 값 |
|---|---|---|---|---|---|
| 1 | 재고 이체 청구목록 조회 | Agent → EMS | 수동 실행 (수신 후 중복 검증, 5.2-1) | `getTransferRequestList()` | `siteid` ("PU10, PU40, P1C4, P1C5, PU30", [TEMP] 임시 요청 필드, 추후 삭제) |
| 2 | To Bin 변경 및 이체승인 | Agent → EMS | ERP 재고 이체 성공 후 | `approveTransfer()` | Bin 요청 필드 (아래) + `siteid`(=REQUEST_SITEID), `userid`("Nanoaxis") |
| 3 | 이체 반려 요청 | Agent → EMS | 반려 발생 시 | `rejectTransfer()` | PARTREQ_OID, TRANS_REJT_REASON(반려사유), `siteid`(=REQUEST_SITEID), `userid`("Nanoaxis") |
| 4 | EMS 재고 원복 요청 | Agent → EMS | 반품, 택배 0수량 건의 ERP 재고 역이체 성공 후, `STOCK_RESTORE_FCT` 적재 후 | `restoreToBin()` | Bin 요청 필드 (아래) |
| 5 | 후속처리(반품, 택배 0건) 대상 조회 | Agent → EMS | 1분 주기 | `getFollowUpTargets()` | 없음 |
| 6 | Agent 처리상태 입력 요청 | (사용안함, 주석 처리)  Agent → EMS | 상태 이력(STOCK_PROCESS_FCT) 등록/갱신 시 (5.5-1) | `sendAgentStatus()` | PARTREQ_OID, AGENT_STATUS(P 처리중 / Y 처리완료 / F 처리실패) |
| 7 | 이체요청 정보 전달 (이체 / 역이체) | Agent → ERP | 가용재고 확인 후 / 원이체 역변환 후 | `sendTransferToErp()` | PARTREQ_OID, PI_* 필드 |

**2·4번 IF Bin 요청 필드** (`BIN_REQUEST_FIELDS`)

| 필드 | 의미 | 2번 IF (이체승인) | 4번 IF (원복) |
|---|---|---|---|
| PARTREQ_OID | 내부 식별키 | 청구 건 | 원이체 건 |
| TRANS_QTY | 이동수량 | ERP에 보낸 이체수량 | 역이체 수량 |
| TO_BIN | 변경한 To Bin | 세 번째 자리를 8로 바꾼 값 | 세 번째 자리를 8로 바꾼 값 (현재 위치) |
| TO_BASKET, TRANS_COST, TO_SITEID, LOCATION, TRANS_REQBY_NM | To Basket, 이체단가, 이체사업장, 창고, 이체요청자 | `STOCK_NEW_FCT` 값 | 원이체 `STOCK_NEW_FCT` 값 |

- To Bin 변경 규칙: `-`로 나눈 세 번째 자리 값을 `8`로 바꿉니다. 예) `TB-01-1-55` → `TB-01-8-55`. 세 번째 자리가 없으면 그 단계는 ERROR입니다.
- 1번 IF는 요청 본문(`siteid`)이 생겨 기본 HTTP 메서드를 POST로 보냅니다 (`transfer.temp.request-list-method`, GET이면 본문 없이 호출). `siteid` 값은 `transfer.temp.request-siteid`, 2·3번의 `userid`는 `transfer.if.ems.userid`로 바꿉니다. 2·3번의 `siteid`는 From 사업장(`REQUEST_SITEID`)이며, 3번은 `STOCK_NEW_FCT.REQUEST_SITEID`를 조회해 넣습니다.
- 2·3번(승인, 반려) 응답은 `IF_SUCYN`, `IF_MSG`, `code`, `message`, `result`입니다. `IF_SUCYN = Y`일 때만 성공이고, `N`이거나 값이 없으면 실패입니다. `code`는 `RESULT_CD`, `message`(없으면 `IF_MSG`)는 `RESULT_MSG`로 `STOCK_PROCESS_FCT`에 저장합니다 (`TransferIfClient.toEmsResult`).
  - 성공: `{"IF_SUCYN":"Y","IF_MSG":"SUCCESS","code":"200","message":"SUCCESS","result":{}}`
  - 실패: `{"IF_SUCYN":"N","IF_MSG":"siteid/userid is required","code":"203","message":"siteid/userid is required","result":null}`
- 4·7번 응답의 처리 성공 여부는 `RESULT_CD`, 오류 메시지는 `RESULT_MSG`로 받는다고 가정했습니다.

- `RestTemplate`으로 JSON을 주고받습니다. 연결 타임아웃은 5초, 응답 타임아웃은 30초입니다.
- 1번과 5번 IF 응답은 배열(`[...]`)로 오든 `{"list"|"data"|"result": [...]}` 형태로 오든 모두 List로 바꿉니다.
- URL은 `transfer-if.properties`에서 읽어 오므로 환경별로 설정만 바꾸면 됩니다.

---

## 3. 테이블

| 테이블 | 설명 | 키 |
|---|---|---|
| `STOCK_NEW_FCT` | 재고이체 신규 팩트. 1번 IF 응답을 그대로 적재 | PARTREQ_OID |
| `STOCK_FU_FCT` | 재고이체 후속 팩트. 반품, 택배 0건 후속처리 (5번 IF 응답) | FOLLOWUP_ID |
| `STOCK_MAPPED_FCT` | ERP 변환 데이터(처리 단위 헤더). 7번 IF로 보내는 PI_* 필드 | PROCESS_ID |
| `STOCK_PROCESS_FCT` | 단계별 상태 이력 | LOG_ID |
| `STOCK_RESTORE_FCT` | 재고이체 원복 팩트. 후속처리에서 [IF-7] ERP 역이체가 성공하면 저장. 적재가 끝나야 IF-04(EMS 재고 원복 요청)를 호출 | FOLLOWUP_ID |
| `STOCK_FIELD_MAP_MST` | ERP 필드 ← EMS 필드 매핑 | ERP_FIELD_NM |
| `STOCK_CODE_MAP_MST` | EMS 창고 → ERP 창고(ERP_PLANT), EMS 사업장 → ERP 사업장(ERP_SL). From, To 공용 | GEMS_LOCATION, GEMS_SITEID |
| `STOCK_MSG_MAP_MST` | 반려, 오류 메시지 문구 (유형은 아래 메시지 유형 참고) | MSG_TYPE_CD, MSG_CD |

**키 관계**

| 자식 컬럼 | → 부모 컬럼 |
|---|---|
| `STOCK_FU_FCT.PARTREQ_OID` | `STOCK_NEW_FCT.PARTREQ_OID` |
| `STOCK_MAPPED_FCT.PARTREQ_OID` | `STOCK_NEW_FCT.PARTREQ_OID` |
| `STOCK_MAPPED_FCT.FOLLOWUP_ID` | `STOCK_FU_FCT.FOLLOWUP_ID` |
| `STOCK_PROCESS_FCT.PROCESS_ID` | `STOCK_MAPPED_FCT.PROCESS_ID` |
| `STOCK_PROCESS_FCT.PARTREQ_OID` | `STOCK_NEW_FCT.PARTREQ_OID` |
| `STOCK_PROCESS_FCT.FOLLOWUP_ID` | `STOCK_FU_FCT.FOLLOWUP_ID` |
| `STOCK_RESTORE_FCT.FOLLOWUP_ID` | `STOCK_FU_FCT.FOLLOWUP_ID` |
| `STOCK_RESTORE_FCT.PROCESS_ID` | `STOCK_MAPPED_FCT.PROCESS_ID` |
| `STOCK_RESTORE_FCT.PARTREQ_OID` | `STOCK_NEW_FCT.PARTREQ_OID` |

- `STOCK_MSG_MAP_MST` 메시지 유형 (기존 DB는 배포할 때 `STOCK_MSG_MAP_MST_ALTER_TYPE.sql` 실행)

| MSG_TYPE_CD | 의미 | MSG_CD |
|---|---|---|
| `INTERNAL` | Agent 내부 업무 반려 | `STOCK_CHECK`, `ERP_MAPPING`, `ORIGINAL_TRANSFER_CHECK` 등 |
| `EXTERNAL` | IF 응답 업무 반려 | IF 응답코드(`201`, `401` 등), `ERP_FAIL`, `REVERSE_FAIL` |
| `COMMON` | 기술 오류 안내 | `ERROR`, `ERROR_CONFIRMED` |
| `MANUAL` | 챗봇 즉시 실행 안내 | 건별 결과 코드 |
| `ERROR_CD` | `AGENT_ERR_CD` 설명 | Agent 오류 코드 |

- `STOCK_NEW_FCT`의 창고/사업장 컬럼 (기존 DB는 배포 전에 `STOCK_TRANSFER_ALTER_LOCATION.sql` 실행)

| 구분 | 창고 코드 | 창고 명 | 사업장 코드 | 사업장 명 |
|---|---|---|---|---|
| From | `LOCATION` | `LOCATION_NM` | `REQUEST_SITEID` | `REQUEST_SITEID_NM` |
| To | `TO_LOCATION` | `TO_LOCATION_NM` | `TO_SITEID` | `TO_SITEID_NM` |

- FK 때문에 입력 순서는 `STOCK_NEW_FCT` → `STOCK_MAPPED_FCT` 헤더 → `STOCK_PROCESS_FCT` 입니다.
- `STOCK_MAPPED_FCT`는 처리(PROCESS_ID)를 시작할 때 헤더 행(PROCESS_ID, PARTREQ_OID)을 먼저 만들고, ERP_MAPPING 단계에서 PI_* 컬럼을 채웁니다.
- `STOCK_MAPPED_FCT`의 컬럼 순서는 PROCESS_ID, PARTREQ_OID, FOLLOWUP_ID, PROCESS_TYPE_CD, PI_* 입니다 (`FROM_SITEID_NM`, `FROM_SITEID` 컬럼은 제거했습니다).
- `STOCK_NEW_FCT.EXEC_TYPE_CD`(TRANS_DT 다음 컬럼)는 실행유형입니다. 스케줄러 실행은 `BATCH`, 챗봇의 즉시 실행 요청(`POST .../run`)은 `MANUAL`로 저장합니다. 최초 적재 값을 유지합니다.
- `STOCK_RESTORE_FCT`는 FOLLOWUP_ID 당 1건이며, 후속처리의 ERP 역이체(`ERP_TRANSFER`)가 성공한 뒤 저장합니다.
  - FOLLOWUP_ID, PARTREQ_OID, PROCESS_ID: 역이체 `STOCK_MAPPED_FCT` 행의 같은 컬럼 값
  - TRANS_QTY: 역이체 수량, TO_BIN: 원복(IF-04) 때 보내는 변경 Bin(세 번째 자리 8)
  - TO_SITEID: 원이체의 From 사업장(`STOCK_NEW_FCT.REQUEST_SITEID`). 값이 없으면(컬럼 추가 전 적재분) NULL로 저장하고 원복은 계속합니다.
  - TO_BASKET, TRANS_COST, TRANS_REQBY_NM: 원이체 `STOCK_NEW_FCT` 값
- `STOCK_CODE_MAP_MST`는 CREATE_DT/ETL_DT 대신 REGR_ID, REG_DTTM, MODR_ID, MOD_DTTM 을 씁니다(마스터 등록자와 수정자 관리용, Agent는 읽기만 합니다).
- 컬럼 타입 기준: `CREATE_DT`, `ETL_DT`는 TIMESTAMP(6), 그 외 일시(`TRANS_REQ_DT`, `TRANS_DT`, `MAXREC_DT`, `TRANS_COMP_DT`, `YE_DELIVERY_DT`)는 DATE(초 단위), 수량·재고는 NUMBER입니다. 이미 만든 테이블은 `db/STOCK_TRANSFER_ALTER_TYPE.sql`로 바꿉니다. 이전 버전 스크립트로 이미 TIMESTAMP(6)으로 바꾼 DB는 `db/STOCK_TRANSFER_ALTER_DATE.sql`을 실행합니다.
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
| STOCK_CHECK | 가용재고 확인 |
| ERP_MAPPING | ERP 변환 및 FCT 적재 |
| ERP_TRANSFER | ERP 이체, 역이체 |
| GEMS_APPROVAL | EMS To Bin 변경 및 이체승인 |
| ORIGINAL_TRANSFER_CHECK | 후속 건 발생 시 원이체 존재여부 확인 |
| GEMS_RESTORE | EMS 재고 원복 요청 (IF-04) |
| GEMS_REJECT | EMS 반려 |

**STATUS_CD 처리상태**

| 코드 | 의미 |
|---|---|
| PENDING | 처리 대기 (챗봇 수신 후 아직 이체 처리 전. STEP_CD=INTAKE) |
| IN_PROGRESS | 처리중 |
| SUCCESS | 성공 |
| REJECTED | 반려 |
| ERROR | 기술오류 |
| UNKNOWN | 결과 미확인 (타임아웃) |
| ERROR_CONFIRMED | 재시도 횟수를 넘겨 최종 오류로 확정, 종료 |

---

## 5. 메인 프로세스 `runTransferProcess()`

### 5.1 전체 흐름

1. 1번 IF로 청구목록을 조회합니다.
2. 응답이 없으면 `NO_DATA`를 반환하고 종료합니다.
3. 중복 검증(5.2-1)으로 수신 목록 내 중복 건과 이미 접수된 건을 처리 대상에서 제외합니다.
4. 필드 매핑 마스터(`STOCK_FIELD_MAP_MST`)는 실행할 때 한 번만 조회합니다.
5. 목록을 한 건씩 처리합니다. 한 건에서 오류가 나도 다음 건은 계속 처리합니다.
6. 처리 건수 요약을 반환합니다.

| 요약 키 | 의미 |
|---|---|
| TOTAL | 수신 건수 |
| EXCLUDED_IN_LIST | 수신 목록 내 중복으로 제외 (5.2-1) |
| EXCLUDED_RECEIVED | 이미 접수된 건으로 제외 (5.2-1) |
| SKIPPED_PENDING | 챗봇 실행 요청에 없는 건이라 건너뜀 (PENDING 유지, 다음 배치에서 처리) |
| FULL | 전량이체 완료 |
| RESUME | EMS 승인 재시도 성공 |
| REJECT | 반려 완료 |
| DUPLICATE | 중복으로 반려 |
| HOLD | ERP 이체가 IN_PROGRESS로 남아 있어 보류 |
| SKIP | 같은 응답 안의 중복이라 건너뜀 |
| ERROR / UNKNOWN | 기술오류 / 결과 미확인 (다음 배치에서 재시도) |
| ERROR_CONFIRMED | 재시도 초과로 최종 오류 확정 |

### 5.2-1 IF-1 수신 후 중복 검증 (`filterNewRequests`)

목록을 받은 직후 아래 두 가지를 공통으로 검증해서 신규 미처리 건만 이체 프로세스로 넘깁니다. 청구목록 조회가 한 곳(`getTransferRequestList()`)이라 IF 호출과 `transfer.test.request-list-source=DB` 테스트 경로 모두 같이 적용됩니다.

- 중복 판단 키(groupKey): `REQNUM` + `WONO` + `ITEMNUM` + `TO_SITEID` 4개 필드(앞뒤 공백 제거).
- **수신 데이터 내 중복**: 같은 groupKey가 다른 `PARTREQ_OID`로 다시 나오면, 목록 순서상 먼저 나온 건만 남기고 나머지를 제외합니다 (`EXCLUDED_IN_LIST`).
- **Agent 기접수**: `STOCK_NEW_FCT`에 같은 groupKey이면서 `PARTREQ_OID`가 다른 행이 있으면 제외합니다 (`EXCLUDED_RECEIVED`, `countReceivedByGroupKey`). 조회용 인덱스는 `IX_STOCK_NEW_FCT_01`입니다.
- 같은 `PARTREQ_OID`는 제외하지 않습니다. 재시도, 승인 재시도, 중복 청구 반려는 아래 5.2의 판단이 그대로 처리합니다.
- groupKey 4개 중 하나라도 비어 있으면 중복 판단을 할 수 없어 두 검증을 건너뛰고(WARN 로그) 기존 `PARTREQ_OID` 기준 판단으로 넘깁니다.
- 제외된 건은 EMS 반려, `STOCK_PROCESS_FCT` 이력 저장 없이 로그만 남깁니다. EMS 목록에 계속 남아 있으면 매 배치마다 다시 수신되고 다시 제외됩니다.
- 먼저 접수된 건이 나중에 반려되거나 오류 확정이 되어도, 같은 groupKey의 다른 `PARTREQ_OID`는 `STOCK_NEW_FCT`에 있는 한 계속 기접수로 보고 제외합니다.

### 5.2 중복·재처리 판단

건마다 먼저 `STOCK_PROCESS_FCT`의 이전 처리 이력(`selectPriorState`)을 확인합니다.

| 이전 처리 이력 | 처리 | 결과 |
|---|---|---|
| 같은 응답 안에 같은 PARTREQ_OID가 또 있음 | 건너뜀. 반려를 보내면 정상인 앞 건까지 반려될 수 있기 때문 | SKIP |
| ERROR_CONFIRMED 이력 있음 | 재시도 초과로 종료된 건이라 더 처리하지 않음 | SKIP |
| EMS 승인 성공, 또는 반려 성공 이력 있음 | 중복 반려 (`GEMS_REJECT`) | DUPLICATE |
| ERP 이체가 IN_PROGRESS로 남음 | 이중 이체 위험이 있어 자동처리 보류, 수동 확인 필요 | HOLD |
| ERP 이체 성공, EMS 승인만 미완료 | 같은 PROCESS_ID로 `GEMS_APPROVAL`만 재시도 | RESUME |
| 직전 `ERP_TRANSFER` 또는 `GEMS_REJECT`가 ERROR / UNKNOWN | 같은 PROCESS_ID로 그 단계만 재시도 (`ERP_TRANSFER`는 저장된 변환 데이터, `GEMS_REJECT`는 저장된 반려사유 사용) | RESUME |
| 이력 없음, 또는 ERP 이체 전 단계에서 오류 | 새 PROCESS_ID로 처음부터 처리 | FULL / REJECT |

### 5.3 신규 처리 단계 (`processNew`)

```
(기반려 확인)    TRANS_REJT_REASON 값 있음 → 처리 대상 제외 (SKIP). 적재, 이력, EMS 반려 요청 없음
  ↓
INTAKE          STOCK_NEW_FCT 적재 (MERGE) + STOCK_MAPPED_FCT 헤더 생성   SUCCESS / ERROR
  ↓
STOCK_CHECK   가용재고 = 총재고 - 라인재고
                요청수량 <= 0          → REJECTED → GEMS_REJECT (요청수량 오류)
                가용재고 <= 0          → REJECTED → GEMS_REJECT (가용재고 없음)
                가용재고 >= 요청수량   → 전량이체 (이체수량 = 요청수량)
                가용재고 < 요청수량    → REJECTED → GEMS_REJECT (가용재고 부족, 부분이체 없음)
  ↓
ERP_MAPPING     필드 매핑 + 코드 매핑 → STOCK_MAPPED_FCT 의 PI_* 갱신   SUCCESS / REJECTED
  ↓
ERP_TRANSFER    7번 IF: ERP 이체정보 전달                   SUCCESS / ERROR / UNKNOWN
                ERP가 실패로 응답 → GEMS_REJECT (반려사유 = 응답코드의 EXTERNAL 문구 → 응답 메시지 → ERP_FAIL 문구)
  ↓
GEMS_APPROVAL   2번 IF: EMS To Bin 변경(세 번째 자리 8) 및 이체승인   SUCCESS / ERROR / UNKNOWN
```

- INTAKE에서 `STOCK_NEW_FCT` 적재나 헤더 생성이 실패하면 `recordIntakeError`가 `INTAKE / ERROR` 이력을 남깁니다. 오류 내용은 `RESULT_MSG`에 들어갑니다.
  - `STOCK_PROCESS_FCT`는 FK 때문에 부모 행이 있어야 하므로, 먼저 키 컬럼(PARTREQ_OID, PROCESS_TYPE_CD)만으로 `STOCK_NEW_FCT` 행을 만들고(이미 있으면 그대로) `STOCK_MAPPED_FCT` 헤더를 만든 뒤 이력을 기록합니다.
  - 값 길이·형식 오류처럼 원본 데이터 때문에 실패한 경우는 키만으로 적재할 수 있어 이력이 남습니다. DB 장애처럼 이것마저 실패하면 로그(`INTAKE 실패 이력 기록 불가`)에만 남습니다.
  - INTAKE ERROR는 중복·보류 판단에 쓰이지 않으므로, 다음 실행 때 같은 건을 신규로 다시 처리합니다. 이때 `STOCK_NEW_FCT` 행은 전체 값으로 갱신됩니다.
- STOCK_CHECK 단계의 RESULT_MSG에는 총재고, 라인재고, 가용재고, 요청수량, 이체수량, 이체유형이 남습니다.
- ERP_TRANSFER 실패 처리는 5.5의 반려 규칙을 따릅니다. ERP가 실패로 응답하면 반려하고, 연결 실패, 5xx, 타임아웃(UNKNOWN)이면 다음 배치 때 `ERP_TRANSFER`만 재시도합니다 (5.5의 재시도 규칙).
- ERP_MAPPING 실패(코드 매핑 없음 등)는 이체 요청을 보낼 수 없으므로 반려합니다. 이력을 `REJECTED`로 바꾸고 `ERP_MAPPING` 문구를 `AGENT_REJT_REASON`에 저장한 뒤 EMS에 반려 요청(IF-03)을 보냅니다.
- GEMS_APPROVAL이 실패하면 ERP 이체는 이미 끝난 상태이므로 반려하지 않고, 다음 배치 때 승인만 재시도합니다 (최대 2회, 5.5의 재시도 규칙).

### 5.4 ERP 변환 (`buildErpMapped`)

1. **필드 매핑 (1:1)**: `STOCK_FIELD_MAP_MST`의 행마다 `ERP 필드 = 원천값[EMS 필드]`로 채웁니다. 현재 기준 데이터는 `PI_MATNR` ← `ITEMNUM`(자재코드), `PI_MENGE` ← `TRANS_QTY`(요청수량) 두 건입니다. 원천값에는 원본 필드 외에 Agent가 계산한 `AVAIL_STOCK_QTY`(가용재고)도 들어 있습니다.
2. **코드 매핑**: 1:1 매핑이 아닌 4개 필드는 `STOCK_CODE_MAP_MST`로 채웁니다. 창고 코드로 `ERP_PLANT`를, 사업장 코드로 `ERP_SL`을 **각각 따로** 조회합니다.

   | ERP 필드 | 조회 키 | 가져오는 값 |
   |---|---|---|
   | `PI_FWER` | `LOCATION`(From 창고) = `GEMS_LOCATION` | `ERP_PLANT` |
   | `PI_FLGO` | `REQUEST_SITEID`(From 사업장) = `GEMS_SITEID` | `ERP_SL` |
   | `PI_TWER` | `TO_LOCATION`(To 창고) = `GEMS_LOCATION` | `ERP_PLANT` |
   | `PI_TLGO` | `TO_SITEID`(To 사업장) = `GEMS_SITEID` | `ERP_SL` |

   조회 결과(중복 제거)가 정확히 1건이 아니면 ERP_MAPPING 실패(반려)입니다. 키 값이 비었거나, 매핑이 없거나, 한 창고에 ERP_PLANT가, 또는 한 사업장에 ERP_SL이 둘 이상이면 모두 해당합니다. 코드 매핑은 필드 매핑 뒤에 하므로 같은 필드가 `STOCK_FIELD_MAP_MST`에 있어도 코드 매핑 값이 우선합니다.
3. **이체수량**: 부분이체가 없으므로 `PI_MENGE`는 필드 매핑대로 요청수량(`TRANS_QTY`)입니다.
4. **기본값**: `PI_BWTAR`, `PI_EKGRP`, `PI_EKORG`, `PI_ZZPURCHASER_ID`가 비어 있으면 properties 기본값을 씁니다.
5. **필수값 확인**: `PI_FWER`, `PI_FLGO`, `PI_TWER`, `PI_TLGO`, `PI_MATNR`, `PI_MENGE` 중 하나라도 비어 있으면 ERROR입니다.

ERP에는 `ERP_REQUEST_FIELDS`에 정의한 `PARTREQ_OID`와 PI_* 필드 10개만 보냅니다. (필수값 확인 대상은 기존 PI_* 6개 그대로입니다.)

### 5.5 외부 IF 단계 실행과 상태 이력 (`runExternalStep`)

외부 IF를 호출하는 단계(ERP_TRANSFER, GEMS_APPROVAL, GEMS_RESTORE, GEMS_REJECT)는 `TransferStepSupport.runExternalStep`으로 같은 방식으로 기록합니다.

1. 호출 전에 `IN_PROGRESS` 이력을 등록합니다.
2. IF를 호출합니다.
3. 결과에 따라 같은 LOG_ID 행의 상태를 갱신합니다.

| 결과 | 상태 | 반려 대상 |
|---|---|---|
| HTTP 2xx, RESULT_CD가 성공 코드(S, SUCCESS, 0000, 200)이거나 없음 (2·3번 IF는 `IF_SUCYN = Y`) | SUCCESS | - |
| HTTP 2xx + 실패 RESULT_CD (2·3번 IF는 `IF_SUCYN`이 Y가 아님), HTTP 4xx (상대가 실패로 응답) | ERROR | 예 |
| HTTP 5xx, 연결 실패 (상대 장애) | ERROR | 아니요 (다음 배치 때 재시도) |
| 요청 후 응답 대기 중 타임아웃 (상대 처리 여부를 모름) | UNKNOWN | 아니요 (다음 배치 때 재시도) |

- 응답의 `RESULT_CD`, `RESULT_MSG`를 이력에 저장합니다. 2·3번 IF는 `code`, `message`를 저장하며, HTTP 4xx/5xx여도 본문에 `code`, `message`가 있으면 그 값을 저장합니다(없으면 HTTP 상태코드와 본문).
- `AGENT_REJT_REASON`은 Agent가 작성한 사유 문구이며 다음 이력에 저장합니다. 그 외 이력에서는 비워 둡니다.
  - `REJECTED`: 반려사유(담당자에게 전송할 문구). `MSG_TYPE_CD = INTERNAL`(Agent 내부 반려) 또는 `EXTERNAL`(IF 응답 반려) 문구
  - `ERROR`, `UNKNOWN`(`AGENT_ERR_CD`를 저장하는 이력): `STOCK_MSG_MAP_MST`의 `MSG_TYPE_CD = COMMON`, `MSG_CD = ERROR` 문구
  - `ERROR_CONFIRMED`(재시도 초과 최종 오류): `MSG_TYPE_CD = COMMON`, `MSG_CD = ERROR_CONFIRMED` 문구. 같은 이력이 `ERROR`에서 `ERROR_CONFIRMED`로 바뀌면 이 문구로 바뀝니다.
  - 기술 오류의 원인은 `AGENT_ERR_CD`에 따로 저장합니다(아래 표). 문구가 마스터에 없거나 조회에 실패하면 코드의 기본 문구를 씁니다. 오류 문구는 담당자에게 전송하지 않고 이력에만 저장합니다.
  - 신규이체: REJECTED 이력을 남긴 뒤 같은 사유로 EMS 반려(`GEMS_REJECT`)를 보냅니다.
  - 후속처리(반품, 택배 0개): EMS로 반려를 보내지 않고 REJECTED 이력에만 저장합니다. 중복 판단은 REJECTED 이력(`REJECTED_CNT`)으로 합니다.
- `AGENT_ERR_CD`는 `STATUS_CD`가 `ERROR` 또는 `UNKNOWN`인 이력에 Agent가 분류한 오류 코드를 저장합니다. `ERROR_CONFIRMED`로 바뀌어도 기존 코드를 유지하고, 반려(`REJECTED`)로 바뀌면 비웁니다. 코드 설명은 `STOCK_MSG_MAP_MST`의 `MSG_TYPE_CD = 'ERROR_CD'` 행입니다(`db/STOCK_MSG_MAP_MST_SEED.sql`).

| AGENT_ERR_CD | 발생 상황 | STATUS_CD |
|---|---|---|
| IF_CONN_FAIL | IF 연결 실패 (연결 거부, 연결 타임아웃 등) | ERROR |
| IF_TIMEOUT | IF 응답 대기 타임아웃 | UNKNOWN |
| IF_HTTP_5XX | 상대 서버 오류 (HTTP 5xx) | ERROR |
| IF_HTTP_4XX | 상대가 요청을 거절 (HTTP 4xx) | ERROR |
| IF_RESULT_FAIL | 상대가 실패 `RESULT_CD`로 응답 | ERROR |
| IF_CALL_ERROR | IF 호출 중 기타 예외 | ERROR |
| INTAKE_FAIL | 적재(INTAKE) 오류 | ERROR |
| DATA_NOT_FOUND | 변환 데이터, 원이체 등 필요한 데이터 없음 | ERROR / ERROR_CONFIRMED |
| BIN_CONVERT_FAIL | To Bin 변환 오류 (형식 불일치) | ERROR |
| SYSTEM_ERROR | 그 외 시스템 오류 (현재 코드에서는 사용하지 않는 예비 코드) | ERROR |

- Agent 내부 반려 문구는 `MSG_TYPE_CD = 'INTERNAL'`에서 단계 코드(`STOCK_CHECK`, `ERP_MAPPING`, `ORIGINAL_TRANSFER_CHECK`)로 조회합니다. 가용재고 부족과 가용재고 없음은 `STOCK_CHECK`, 후속처리 원이체 미확인은 `ORIGINAL_TRANSFER_CHECK`를 씁니다. 신규이체의 ERP 변환 오류(코드/필드 매핑 마스터 누락 등)는 반려 대상이며 `ERP_MAPPING` 문구로 반려합니다(`ERP_MAPPING` 이력을 `REJECTED`로 바꾸고 EMS에 반려 요청). `ERROR`, `ERROR_CONFIRMED` 문구는 기술 오류 이력의 `AGENT_REJT_REASON`에 저장할 때 조회합니다.
- 상태 갱신 자체가 실패하면 `IN_PROGRESS`가 남습니다. ERP_TRANSFER, GEMS_RESTORE라면 다음 실행 때 보류 대상이 되므로 이중 처리를 막을 수 있습니다.

**재시도 규칙 (IF 응답 오류, 타임아웃)**

- 대상은 외부 IF 호출 단계의 다음 실패입니다.
  - 타임아웃(UNKNOWN)
  - 상대가 응답하지 않은 ERROR (5xx, 연결 실패)
  - GEMS_APPROVAL, GEMS_RESTORE, GEMS_REJECT의 모든 ERROR
- 상대가 실패로 응답해 반려하는 `ERP_TRANSFER`(위 표의 반려 대상 "예")는 재시도하지 않고 바로 반려합니다.
- 재시도 주기는 다음 배치입니다. 신규이체는 다음 `runTransferProcess` 실행 때, 후속처리는 다음 1분 주기 때 합니다. 한 배치에서 같은 건을 여러 번 호출하지 않습니다.
- 최대 재시도는 2회입니다 (`transfer.retry.max`). 최초 호출 1회와 재시도 2회, 총 3회 호출해 모두 실패하면 마지막 이력의 `STATUS_CD`를 `ERROR_CONFIRMED`로 바꾸고 종료합니다. 이후 배치에서는 SKIP하고 반려도 보내지 않습니다.
- 실패 횟수는 `STOCK_PROCESS_FCT`에서 같은 PARTREQ_OID, 처리유형, 단계의 ERROR / UNKNOWN / ERROR_CONFIRMED 이력 건수로 셉니다 (`countStepFailures`).
- 재시도는 같은 PROCESS_ID로 이력을 이어 남기고 실패한 단계부터 다시 합니다. `selectRetryTarget`이 가장 최근에 실패한 `ERP_TRANSFER` / `GEMS_REJECT` 이력을 찾습니다. ERP_TRANSFER는 `STOCK_MAPPED_FCT`에 저장된 변환 데이터를, GEMS_REJECT(신규이체만)는 같은 처리의 REJECTED 이력에 저장된 `AGENT_REJT_REASON`을 그대로 씁니다. GEMS_APPROVAL, GEMS_RESTORE는 ERP 이체 성공 이력(`ERP_DONE_PROCESS_ID`)으로 찾아 이어서 합니다.
- **주의**: ERP_TRANSFER가 타임아웃(UNKNOWN)이어도 재시도합니다. ERP가 같은 PARTREQ_OID를 중복 요청으로 걸러내지 못하면 이중 이체가 될 수 있습니다. ERP 이체가 `IN_PROGRESS`로 남은 경우(이력 갱신 실패)는 기존처럼 보류하고 수동 확인합니다.
- INTAKE 같은 내부 단계의 오류는 이 규칙의 대상이 아니며 기존대로 다음 배치에서 다시 처리합니다.

**외부 IF 실패 시 반려 규칙 (IF-03, `rejectOnStepFailure`)**

ERP 이체(신규이체)와 ERP 역이체(후속처리)가 위 표의 "반려 대상"으로 실패하면 다음 순서로 반려합니다.

1. 반려사유를 정합니다. 응답코드(`RESULT_CD`, HTTP 4xx는 상태코드)가 `STOCK_MSG_MAP_MST`에 `MSG_TYPE_CD = 'EXTERNAL'`로 등록돼 있으면 그 문구를, 없으면 응답 메시지(`RESULT_MSG`)를, 둘 다 없으면 `EXTERNAL`의 ERP_FAIL / REVERSE_FAIL 문구를 씁니다.
2. 3번 IF로 EMS 반려사유 필드(`TRANS_REJT_REASON`)에 반려사유를 담아 반려를 요청합니다(실패한 ERP 단계 이력은 `REJECTED`로 바꾸고 `AGENT_REJT_REASON`에 반려사유를 저장합니다. 응답 메시지는 `RESULT_MSG`로 남습니다. 후속처리는 EMS 전송 없이 이력만 저장합니다).

가용재고 부족 등 처리 과정에서 생긴 반려도 같은 3번 IF로 반려사유 필드에 담아 보냅니다.

### 5.5-1 Agent 처리상태 입력 (IF-06) - 사용안함

> **현재 사용하지 않습니다.** 호출 코드(`TransferStepSupport.notifyAgentStatus`, `TransferIfClient.sendAgentStatus`)와 경로 설정(`transfer.if.ems.path.agent-status`)을 주석 처리했습니다. 아래는 다시 사용할 때를 위한 설계입니다.

`STOCK_PROCESS_FCT` 이력을 등록(insert)하거나 갱신(update)할 때마다 처리유형, `STEP_CD`, `STATUS_CD`로 처리상태를 판단해 EMS에 입력 요청(IF-06)을 보냅니다 (`TransferStepSupport.agentStatusOf` / `notifyAgentStatus`).

| 구분 | STEP_CD / STATUS_CD | AGENT_STATUS |
|---|---|---|
| 공통 | INTAKE / IN_PROGRESS | P (처리중) |
| 신규 | GEMS_APPROVAL / SUCCESS | Y (처리완료) |
| 신규 | GEMS_REJECT / SUCCESS | F (처리실패) |
| 신규 | 무관 / ERROR_CONFIRMED | F |
| 후속 | GEMS_RESTORE / SUCCESS | Y |
| 후속 | 무관 / REJECTED | F |
| 후속 | 무관 / ERROR_CONFIRMED | F |

- 요청: `PARTREQ_OID`(내부 식별키), `AGENT_STATUS`. 응답: 처리 성공 여부(`RESULT_CD`), 오류 메시지(`RESULT_MSG`). 경로는 `transfer.if.ems.path.agent-status`(기본 `/if/transfer/agent-status`)입니다.
- 위 표에 없는 조합은 호출하지 않습니다. 신규의 REJECTED는 EMS 반려 요청(GEMS_REJECT)이 성공한 뒤에 F가 나갑니다.
- INTAKE를 `IN_PROGRESS`로 먼저 등록한 뒤 `SUCCESS`로 바꿉니다. 기반려 건은 INTAKE 전에 SKIP 되어 이력이 남지 않습니다.
- 이미 처리된 건의 중복 청구 반려는 원 처리의 상태(Y 등)를 덮어쓰지 않도록 IF-06을 호출하지 않습니다.
- IF-06 호출이 실패해도(오류 응답, 연결 실패, 타임아웃) 처리 흐름에는 영향이 없고 로그만 남깁니다. 재시도하지 않습니다.
- 후속처리의 `PARTREQ_OID`는 원 신규이체와 같으므로 후속처리 상태(P / Y / F)가 같은 식별키의 상태를 갱신합니다.

### 5.6 반려 메시지

반려사유 문구는 `STOCK_MSG_MAP_MST`에서 `MSG_TYPE_CD = 'INTERNAL'`(Agent 내부 반려), `'EXTERNAL'`(IF 응답 반려: ERP_FAIL, REVERSE_FAIL, 응답코드)로 조회합니다. 마스터에 없거나 조회가 실패하면 코드에 정의한 기본 문구를 씁니다.

| MSG_TYPE_CD | MSG_CD | 기본 문구 |
|---|---|---|
| INTERNAL | DUPLICATE | 중복 이체 청구 |
| INTERNAL | NO_STOCK | 가용재고 없음 |
| INTERNAL | INVALID_QTY | 요청수량 오류 |
| INTERNAL | SHORT_STOCK | 가용재고 부족 (부분이체 불가) |
| EXTERNAL | ERP_FAIL | ERP 재고 이체 실패 (응답코드 문구와 응답 메시지가 없을 때) |
| EXTERNAL | REVERSE_FAIL | ERP 재고 역이체 실패 (응답코드 문구와 응답 메시지가 없을 때) |
| INTERNAL | ORIGINAL_NOT_FOUND | 원이체 내역 없음 (후속처리) |
| INTERNAL | MAPPING_FAIL | 역이체 변환 실패 (후속처리) |

기반려 건(EMS가 `TRANS_REJT_REASON`을 채워 보낸 건)은 처리 대상에서 제외(SKIP)하므로 Agent는 반려 요청을 보내지 않습니다.

### 5.7 숫자 처리

- `STOCK_NEW_FCT`의 Number 컬럼(`NEW_NUMBER_FIELDS`: CURBAL, REQUEST_CURBAL, LINE_INV, LASTCODE, TRANS_QTY, TRANS_COST)은 적재 전에 `BigDecimal`로 정규화합니다. 값이 없으면 null을 그대로 둡니다.
- 계산할 때 null이나 빈 값은 0으로 봅니다. `"1,000"`처럼 쉼표가 있는 문자열도 처리합니다.
- `double`로 계산하면 소수점 오차가 생길 수 있어 `BigDecimal`을 씁니다.
- 일시 컬럼(`NEW_DATETIME_FIELDS`: TRANS_REQ_DT, TRANS_DT, MAXREC_DT / `FU_DATETIME_FIELDS`: TRANS_COMP_DT, YE_DELIVERY_DT)은 적재 전에 `Timestamp`로 바꿉니다(DATE 컬럼이라 초 미만은 버립니다). 해석할 수 없는 값은 경고 로그에 원문을 남기고 NULL로 적재하며, 이체 처리는 계속합니다.

### 5.8 트랜잭션

외부 IF 호출이 섞여 있어서 `@Transactional`로 묶지 않습니다. 하나로 묶으면 DB는 롤백되는데 EMS/ERP에는 이미 반영되어 데이터가 어긋날 수 있습니다. 그리고 `IN_PROGRESS` 이력이 외부 호출 전에 바로 커밋되어야 결과 미확인 건을 추적할 수 있습니다.

### 5.9 동시 실행 방지 (실행 락)

배치(스케줄러)와 챗봇 즉시 실행(`POST .../run`, `POST .../follow-up/run`)이 겹치거나 WAS 2대에서 동시에 실행되어도 같은 프로세스는 한 번에 하나만 돕니다. 로드밸런싱과 Active-Standby 모두 같은 방식입니다.

- 락은 DB 테이블 `STOCK_AGENT_LOCK`에 두고, 신규이체(`TRANSFER_NEW`)와 후속처리(`TRANSFER_FOLLOWUP`)는 서로 독립입니다.
- 실행 시작 때 락 행을 `UPDATE`로 선점합니다. 소유자가 없거나 만료된 경우에만 성공하고, 동시에 시도하면 Oracle 행 잠금 때문에 한쪽만 성공합니다. 같은 JVM 안의 중복 호출도 같은 방식으로 막힙니다.
- 선점에 실패하면 기다리지 않고 바로 아래 응답을 돌려줍니다. 챗봇은 `RESULT=ALREADY_RUNNING`이면 `MESSAGE`를 사용자에게 보여주면 됩니다. 스케줄러는 건너뛰고 다음 주기에 다시 실행합니다.

```json
{
  "RESULT": "ALREADY_RUNNING",
  "MESSAGE": "현재 재고 이체 처리가 진행 중입니다. 잠시 후 다시 요청해 주세요.",
  "RUNNING_EXEC_TYPE": "BATCH",
  "RUNNING_SINCE": "2026-12-14 14:00:12",
  "RUNNING_OWNER": "was01"
}
```

- 건마다 락 만료 시각을 연장합니다(`transfer.lock.expire-minutes`, 기본 10분). 서버가 비정상 종료되어 락이 남아도 만료 시각이 지나면 다음 실행이 선점합니다.
- 락 만료 후 다른 실행이 선점해서 내 락을 잃으면(`RESULT=LOCK_LOST`) 중복 처리를 막기 위해 남은 건을 처리하지 않고 중단합니다. 건 하나의 처리 시간이 만료 시간(10분)보다 길 가능성이 있으면 값을 늘려주세요.
- 실행이 끝나면(예외 포함) 락을 해제합니다. 해제 실패 시에도 만료 시각에 풀립니다.
- 건 단위 중복 방어(`selectPriorState` 등)는 그대로 유지합니다. 락은 실행 단위, 이 방어는 건 단위입니다.

---

## 5-2. 후속처리 프로세스 `runFollowUpProcess()` (IF-05)

반품, 택배 0개 수량이 발생한 건을 EMS에서 조회해 ERP 역이체와 EMS To Bin 원복을 합니다. `TransferScheduler`가 1분 주기로 실행합니다(이전 실행이 끝나고 1분 뒤).

### 처리유형 판단

| 처리유형 (PROCESS_TYPE_CD) | 조건 | 역이체 수량 |
|---|---|---|
| ZERO_DELIVERY (택배 0개) | `YE_DELIVERYQTY = 0` | 원이체 수량 전량 (`PI_MENGE`) |
| RETURN (반품) | `YE_RTNQTY > 0` | `YE_RTNQTY` |
| (대상 아님) | 둘 다 아님, 또는 `YE_DELIVERYQTY` 값 없음 | - (SKIP) |

둘 다 해당하면 택배 0개(전량 역이체)를 우선합니다.

### 처리대상 확인 (중복, 처리중)

같은 PARTREQ_OID와 처리유형의 `STOCK_PROCESS_FCT` 이력으로 판단합니다(`selectPriorState`).

| 이전 처리 이력 | 처리 | 결과 |
|---|---|---|
| 같은 응답 안에 같은 PARTREQ_OID + 처리유형 | 건너뜀 | SKIP |
| ERROR_CONFIRMED 이력 있음 | 재시도 초과로 종료된 건. 대상 아님 (반려하지 않음) | SKIP |
| To Bin 원복 성공, 또는 반려 성공 이력 있음 | 중복. 대상 아님 (반려하지 않음) | DUPLICATE |
| ERP 역이체 또는 To Bin 원복이 IN_PROGRESS로 남음 | 처리중. 보류 (수동 확인) | HOLD |
| ERP 역이체 성공, 원복 미완료 | 같은 PROCESS_ID로 `STOCK_RESTORE_FCT` 적재(다시 저장해도 같은 행 갱신)부터 `GEMS_RESTORE`까지 재시도 | RESUME |
| 직전 `ERP_TRANSFER`(역이체) 또는 `GEMS_REJECT`가 ERROR / UNKNOWN | 같은 PROCESS_ID로 그 단계만 재시도 | RESUME |
| 그 외 | 새 FOLLOWUP_ID, PROCESS_ID로 처리 | RESTORED / REJECT 등 |

### 처리 단계

```
INTAKE                   STOCK_FU_FCT 적재 + STOCK_MAPPED_FCT 헤더 생성      SUCCESS / ERROR
  ↓
ORIGINAL_TRANSFER_CHECK  원이체 = 같은 PARTREQ_OID 의 NEW_TRANSFER 중 ERP 이체 성공한 마지막 처리
                         없으면 REJECTED → GEMS_REJECT (원이체 내역 없음)
  ↓
ERP_MAPPING              원이체 STOCK_MAPPED_FCT 값 기준으로 From/To 역변환 + 역이체 수량
                         PI_FWER ↔ PI_TWER, PI_FLGO ↔ PI_TLGO, 나머지 PI_* 는 원이체 값 그대로
                         수량 0 이하·원이체 수량 초과·필수값 누락 → REJECTED → GEMS_REJECT (역이체 변환 실패)
  ↓
ERP_TRANSFER             7번 IF: ERP 역이체 요청                          SUCCESS / ERROR / UNKNOWN
                         ERP가 실패로 응답 → GEMS_REJECT (반려사유 = 응답코드의 EXTERNAL 문구 → 응답 메시지 → REVERSE_FAIL 문구)
  ↓
GEMS_RESTORE             4번 IF: EMS 재고 원복 요청 (STOCK_RESTORE_FCT 적재 후)                    SUCCESS / ERROR / UNKNOWN
```

- **역변환 기준**: 원이체 때 ERP에 실제로 보낸 값(`STOCK_MAPPED_FCT`)을 뒤집습니다. 마스터를 다시 조회하지 않으므로, 원이체 이후 코드 매핑이 바뀌어도 원이체와 정확히 반대로 움직입니다.
- **원복 실패**: ERP 역이체가 이미 끝났으므로 반려하지 않습니다. 다음 1분 주기 때 원복만 재시도합니다 (최대 2회, 초과하면 ERROR_CONFIRMED). 재시도 규칙은 5.5와 같습니다.
- **원이체가 없는 건**: `STOCK_FU_FCT`가 `STOCK_NEW_FCT`를 FK로 참조하므로, `STOCK_NEW_FCT` 행이 없으면 키 컬럼만으로 만든 뒤 적재하고 반려 이력을 남깁니다.
- **INTAKE 실패**: 신규이체와 같이 `recordIntakeError`가 키 컬럼만으로 부모 행(`STOCK_NEW_FCT`, `STOCK_FU_FCT`, `STOCK_MAPPED_FCT`)을 만들고 `INTAKE / ERROR` 이력을 남깁니다.
- **FOLLOWUP_ID**: `FU` + `YYYYMMDD` + 10자리 순번(`SEQ_STOCK_FOLLOWUP_ID`). 처리할 때마다 새로 채번합니다.

### 실행 요약

| 키 | 의미 |
|---|---|
| RESTORED | 역이체 + To Bin 원복 완료 |
| RESUME | To Bin 원복 재시도 성공 |
| REJECT | 반려 완료 |
| DUPLICATE | 이미 처리된 건 (대상 아님) |
| HOLD / SKIP / ERROR / UNKNOWN | 신규이체와 같음 |

---

## 6. SQL 매퍼 (`transfer-agent.xml`)

| SQL ID | 설명 |
|---|---|
| `selectNextProcessId` | PROCESS_ID 채번 |
| `mergeStockNew` | 신규 팩트 적재. 이미 있으면 최신 EMS 값으로 갱신 |
| `mergeStockNewKeyOnly` | 키 컬럼만으로 STOCK_NEW_FCT 부모 행 생성 (INTAKE 실패, 원이체 없는 후속처리 건) |
| `selectStockNewByOid` | 원이체 STOCK_NEW_FCT 행 조회 (4번 IF 요청 구성) |
| `countReceivedByGroupKey` | IF-1 수신 후 기접수 검증 (같은 groupKey, 다른 PARTREQ_OID 건수) |
| `selectNextFollowupId` / `insertStockFu` | FOLLOWUP_ID 채번 / 5번 IF 후속처리 대상 적재 |
| `mergeStockFuKeyOnly` | 후속처리 INTAKE 실패 시 키 컬럼만으로 STOCK_FU_FCT 행 생성 |
| `selectOriginalTransfer` | 후속처리 원이체(ERP 이체 성공한 마지막 신규이체)의 변환 데이터 조회 |
| `insertStockMapped` / `updateStockMapped` | 처리 헤더 생성(INTAKE) / ERP 변환 데이터(PI_*) 갱신(ERP_MAPPING) |
| `selectStockMappedByProcessId` | ERP 변환 데이터 조회 (승인 재시도용) |
| `insertStockProcess` | 상태 이력 등록. `selectKey`로 LOG_ID 채번 |
| `updateStockProcess` | 상태 이력 결과 갱신 |
| `selectPriorState` | 처리유형별 중복·처리중·재처리 판단용 이전 이력 요약 (CONFIRMED_CNT 포함) |
| `countStepFailures` | IF 단계 실패 횟수 (재시도 횟수 판단) |
| `selectRetryTarget` | 재시도 대상(최근 실패한 ERP_TRANSFER / GEMS_REJECT 이력) 조회 |
| `insertLockIfMissing` / `acquireLock` / `renewLock` / `releaseLock` / `selectLock` | 실행 락(`STOCK_AGENT_LOCK`) 생성, 선점, 연장, 해제, 조회 |
| `selectFieldMapList` / `selectMessage` | 필드 매핑, 메시지 마스터 조회 |
| `selectErpPlantByLocation` / `selectErpSlBySiteid` | 코드 매핑 조회 (창고 → ERP_PLANT / 사업장 → ERP_SL, From / To 공용) |

파라미터에는 `jdbcType`을 지정하지 않습니다. MyBatis 기본값(`jdbcTypeForNull=OTHER`)이면 Oracle에서 null 바인딩 시 `부적합한 열 유형: 1111`(ORA-17004) 오류가 나므로, 실제 프로젝트의 MyBatis 설정에 `jdbcTypeForNull=NULL`이 있어야 합니다.

프로젝트 SqlSession은 파라미터를 `p`(요청 파라미터)와 `g`(공통 정보)로 감싸서 넘기므로, 모든 파라미터는 `#{p.PARTREQ_OID}`처럼 `p.`를 붙여 참조합니다. `selectKey`의 `keyProperty`도 `p.LOG_ID`입니다. 이 형태로 쓰지 않으면 `Parameter 'XXX' not found. Available parameters are [p, g]` 오류가 납니다.

---

## 7. 실행 방법

### 7.-1 빌드 방법 (Gradle)

- JDK 17 이상이 필요합니다. Spring Boot 3 기준이라 `jakarta.*` 네임스페이스를 씁니다 (`javax.*` 아님).
- `./gradlew compileJava` : 컴파일만, `./gradlew build` : 컴파일 + 테스트 + jar (Windows는 `gradlew.bat`).
- 의존성은 Maven Central에서 받습니다 (`spring-boot-starter-web`, `mybatis-spring-boot-starter`, `ojdbc8`). 사내 저장소를 쓰면 `build.gradle`의 `repositories`에 추가하세요.
- 이 저장소에는 `@SpringBootApplication` 메인 클래스와 `SqlSession` 구성(`p`/`g` 파라미터 래퍼)이 없어 실행 가능한 jar(`bootJar`)는 만들지 않고 일반 jar만 만듭니다. 메인 클래스와 `SqlSession` 구성은 실제 프로젝트 쪽에 있습니다.

### 7.0 챗봇 이체요청 API (수신 / 실행)

`POST /bp/pur/transfer/run` (EXEC_TYPE_MANUAL). JSON 본문의 `partreq_oids` 유무로 분기합니다. 처리는 `TransferManualService`가 맡고 이체 로직은 `TransferService`를 그대로 씁니다. `request_id`, `requested_by`는 로그에만 남깁니다.

**수신** (`partreq_oids` 없음/빈 배열): IF-1 청구목록을 받아 중복 검증(5.2-1) 후 이력이 없는 건만 `STOCK_PROCESS_FCT`에 `INTAKE / PENDING`으로 저장합니다. 이체 처리는 하지 않으며 `STOCK_NEW_FCT.EXEC_TYPE_CD`는 비워 둡니다(이체 처리를 시작할 때 BATCH/MANUAL이 채워짐).

```json
요청 { "request_id": "REQ-1", "requested_by": "hong" }
응답 { "mode": "RECEIVE", "result": "SUCCESS", "loaded_count": 12,
       "loaded_at": "2026-12-11T10:15:03+09:00", "message": "신규 청구 12건 적재 완료" }
```

**실행** (`partreq_oids` 있음): 요청한 건만 이체 처리합니다. 실행 락을 잡고 건별로 분류해 즉시 응답하고, 이체 처리는 백그라운드 스레드에서 진행합니다(비동기). 요청하지 않은 PENDING 건은 건너뛰고 다음 배치에서 처리합니다. 실행 때 IF-1 목록을 다시 조회하므로 재고는 실행 시점 기준입니다.

```json
요청 { "request_id": "REQ-2", "requested_by": "hong", "partreq_oids": ["486400", "486401"] }
응답 { "mode": "EXECUTE", "request_id": "REQ-2", "result": "PARTIAL",
       "items": [ { "partreq_oid": "486400", "result": "EXECUTED", "message": "실행 시작" },
                  { "partreq_oid": "486401", "result": "COMPLETED",
                    "message": "해당 이체요청 건은 이미 처리가 완료된 건으로, 즉시 실행이 불가합니다." } ],
       "message": "" }
```

| 건별 result | 판단 (우선순위 순) | 실행 |
|---|---|---|
| COMPLETED | GEMS_APPROVAL 성공 이력 | 불가 |
| REJECTED | 반려 이력 | 불가 |
| ERROR | ERROR / UNKNOWN / ERROR_CONFIRMED 이력 (재시도는 배치가 함) | 불가 |
| ALREADY_RUNNING | ERP 이체 진행 중 또는 승인 대기. 락이 잡혀 있어도 이 값 | 불가 |
| EXECUTED | PENDING, 또는 이력은 없고 현재 IF-1 목록에 있음 | 실행 |
| NOT_FOUND | 이력도 목록에도 없음 | 불가 |

전체 result: 전부 EXECUTED면 SUCCESS, 일부면 PARTIAL, 없으면 FAIL. 락이 잡혀 있으면(배치 또는 다른 요청 실행 중) 전부 ALREADY_RUNNING, FAIL, 안내 message. 안내 문구는 `STOCK_MSG_MAP_MST`(`MSG_TYPE_CD=MANUAL`)에서 가져오고 없으면 코드의 기본 문구를 씁니다.

**PENDING 이어받기**: PENDING 건을 처리할 때(챗봇 실행, 배치 모두) 수신 때 만든 `PROCESS_ID`를 그대로 쓰고 `STOCK_MAPPED_FCT` 헤더와 INTAKE 이력은 새로 만들지 않고 PENDING 행을 IN_PROGRESS로 바꿔 이어갑니다. INTAKE에서 오류가 나면 PENDING으로 남아 다음 배치가 다시 처리합니다. 배치는 `partreq_oids` 없이 전체를 바로 처리하므로 PENDING 건도 함께 처리합니다.

**PC 확인 시나리오** (`TEST_STOCK_NEW_FCT_EMS.sql` 기준)
1. 수신 호출 → `STOCK_PROCESS_FCT`에 INTAKE/PENDING, `EXEC_TYPE_CD` NULL. 재호출해도 중복 적재 없음
2. 일부 `partreq_oids`로 실행 → 요청 건만 이체, 나머지는 PENDING 유지
3. 배치 실행 → 남은 PENDING 이체 처리 (같은 `PROCESS_ID`, `EXEC_TYPE_CD`=BATCH)
4. 완료/반려/오류 건 재요청 → 건별 안내 문구

| URL | 설명 |
|---|---|
| `POST /bp/pur/transfer/run` | 챗봇 이체요청 API. `partreq_oids` 없으면 수신(PENDING 적재), 있으면 실행 (7.0 참고) |
| `POST /bp/pur/transfer/follow-up/run` | 후속처리 프로세스 1회 실행 |
| `GET/POST /bp/pur/transfer/follow-up` | 5번 IF 후속처리 대상 조회만 (처리하지 않음) |

**이체요청(신규이체) 스케줄** (`transfer-if.properties`)

| 설정 | 기본값 | 설명 |
|---|---|---|
| `transfer.request.schedule.enabled` | false (비활성화) | 스케줄 사용 여부. true 로 바꿔야 켜짐. 미설정이어도 false |
| `transfer.request.schedule.fixed-delay-ms` | 1800000 (30분) | 이전 실행 종료 후 다음 실행까지 간격 |
| `transfer.request.schedule.initial-delay-ms` | 5000 (5초) | 기동 후 첫 실행까지 대기 |

켜면 `runTransferProcess`(1번 IF 조회 후 건별 처리)를 주기마다 실행합니다. 실패한 ERP 이체와 EMS 반려의 재시도(5.5)도 이 주기마다 한 번씩 일어납니다.

**후속처리 스케줄** (`transfer-if.properties`)

| 설정 | 기본값 | 설명 |
|---|---|---|
| `transfer.followup.schedule.enabled` | false (비활성화) | 스케줄 사용 여부. true 로 바꿔야 켜짐. 미설정이어도 false |
| `transfer.followup.schedule.fixed-delay-ms` | 60000 | 이전 실행 종료 후 다음 실행까지 간격 |
| `transfer.followup.schedule.initial-delay-ms` | 5000 (5초) | 기동 후 첫 실행까지 대기 |
| `transfer.lock.expire-minutes` | 10 (분) | 실행 락(`STOCK_AGENT_LOCK`) 만료 시간. 건마다 연장되므로 건 하나 처리 시간보다 길게 설정 |

- 여러 서버에서 동시에 켜면 같은 건을 중복 처리할 수 있으므로 한 서버에서만 켭니다.
- `TransferScheduler`에 `@EnableScheduling`을 붙여 두었습니다. 프로젝트 설정에 이미 있으면 지워도 됩니다.
- 신규이체(`runTransferProcess`)는 기본적으로 수동 실행(`POST`)입니다. 위 이체요청 스케줄을 켜면 주기 실행도 됩니다.
- 두 스케줄은 Spring 기본 스케줄러(스레드 1개)에서 번갈아 실행되므로 동시에 겹치지 않습니다.

---

### 7.1 [임시] 1번 IF 연동 전 테스트

EMS 1번 IF가 연동되기 전에는 `STOCK_NEW_FCT_EMS` 테이블을 EMS 응답 대신 사용합니다.

1. `db/TEST_STOCK_NEW_FCT_EMS.sql`을 실행합니다. 이 스크립트는 다음을 합니다.
   - `STOCK_NEW_FCT`와 같은 구조로 `STOCK_NEW_FCT_EMS`를 만듭니다(PK 없음).
   - 테스트용 코드 매핑(`WH01`/`SL01` → `1000`/`1100`, `WH02`/`SL02` → `2000`/`2100`)을 넣습니다.
   - 테스트 케이스 6행을 넣습니다.
2. `transfer-if.properties`에 `transfer.test.request-list-source=DB`를 설정합니다. 값이 없거나 `IF`이면 원래대로 1번 IF를 호출합니다.
3. `POST /bp/pur/transfer/run`으로 실행한 뒤 `STOCK_PROCESS_FCT`에서 결과를 확인합니다.

| 테스트 건 | 조건 | 기대 결과 |
|---|---|---|
| TEST-001 | 가용 80 ≥ 요청 50 | 전량이체 (FULL) |
| TEST-002 | 가용 20 < 요청 50 | 반려 (SHORT_STOCK, 부분이체 없음) |
| TEST-003 | 가용 0 | 반려 (가용재고 없음) |
| TEST-004 | TRANS_REJT_REASON 있음 | 처리 대상 제외 (SKIP, 기반려) |
| TEST-005 | 요청수량 0 | 반려 (요청수량 오류) |
| TEST-001 (2번째 행) | 같은 목록 안의 중복 | 건너뜀 (SKIP) |

- 1번 IF만 테이블로 대체합니다. 2·3·7번 IF는 실제 EMS/ERP URL로 호출하므로, 연결할 수 없으면 해당 단계가 `ERROR`로 기록됩니다.
- 다시 테스트하려면 스크립트 하단의 초기화 DELETE 문으로 `TEST-%` 건의 처리 결과를 지웁니다. 지우지 않으면 이전 이력 때문에 중복·보류·승인 재시도로 분기됩니다.
- 임시 코드는 모두 `[TEMP]` 주석으로 표시했습니다. EMS 연동이 끝나면 테이블, SQL(`selectTestEmsRequestList`), Repository 메서드, Service 분기, properties 설정을 삭제합니다.

### 7.2 [임시] 5번 IF 연동 전 후속처리 테스트

EMS 5번 IF가 연동되기 전에는 `STOCK_FU_FCT_EMS` 테이블을 후속처리 대상 응답 대신 사용합니다.

1. `db/TEST_STOCK_FU_FCT_EMS.sql`을 실행합니다. 이 스크립트는 다음을 합니다.
   - 5번 IF 응답 필드와 같은 컬럼으로 `STOCK_FU_FCT_EMS`를 만듭니다(PK 없음, 조회 순서용 `SORT_SEQ` 추가).
   - 원이체 성공 이력을 직접 넣습니다(`TEST-FU-001`~`003`의 `STOCK_NEW_FCT`, `STOCK_MAPPED_FCT`, `STOCK_PROCESS_FCT` ERP_TRANSFER SUCCESS). ERP 연동 없이 원이체 확인 단계를 통과시키기 위해서입니다.
   - 테스트 케이스 6행을 넣습니다.
2. `transfer-if.properties`에 `transfer.test.followup-source=DB`를 설정합니다. 값이 없거나 `IF`이면 원래대로 5번 IF를 호출합니다.
3. `POST /bp/pur/transfer/follow-up/run`으로 실행하거나 스케줄(1분 주기)을 기다린 뒤 `STOCK_PROCESS_FCT`에서 결과를 확인합니다. `GET /bp/pur/transfer/follow-up`도 같은 테이블을 조회합니다.

| 테스트 건 | 조건 | 기대 결과 |
|---|---|---|
| TEST-FU-001 | YE_DELIVERYQTY = 0, 원이체 50 | ZERO_DELIVERY, 역이체 50 (From/To 반대) → To Bin 원복 |
| TEST-FU-002 | YE_RTNQTY = 10, 원이체 30 | RETURN, 역이체 10 → To Bin 원복 |
| TEST-FU-003 | YE_RTNQTY = 25 > 원이체 20 | ERP_MAPPING 실패 → 반려 |
| TEST-FU-004 | 원이체 없음 | ORIGINAL_TRANSFER_CHECK 실패 → 반려 |
| TEST-FU-005 | YE_DELIVERYQTY 없음, YE_RTNQTY = 0 | 처리 대상 아님 (SKIP) |
| TEST-FU-002 (2번째 행) | 같은 목록 안의 중복 | 건너뜀 (SKIP) |

- 5번 IF만 테이블로 대체합니다. 7번 IF(ERP 역이체)와 3·4번 IF(반려, To Bin 원복)는 실제 URL로 호출하므로, 연결할 수 없으면 해당 단계가 `ERROR`로 기록되고 다음 실행 때 재시도됩니다(`transfer.retry.max` 초과 시 `ERROR_CONFIRMED`).
- 스케줄이 켜져 있으면 1분마다 같은 테이블을 다시 읽습니다. 이미 처리한 건은 이력 때문에 종료·보류·재시도로 분기되므로 중복 처리되지는 않지만, 한 번만 돌려 보려면 스케줄을 끄고 수동 실행합니다.
- 다시 테스트하려면 스크립트 하단의 초기화 DELETE 문으로 `TEST-FU-%` 건을 지우고 2번 시드부터 다시 실행합니다.
- 7.1 신규이체 테스트로 ERP 이체에 성공한 건(예: `TEST-001`)은 시드 없이 `STOCK_FU_FCT_EMS`에 행만 추가하면 후속처리할 수 있습니다.
- EMS 연동이 끝나면 테이블, SQL(`selectTestFollowUpList`), Repository 메서드, `TransferFollowUpService.getFollowUpTargets()`의 분기, properties 설정을 삭제합니다.

### 7.3 Oracle 없이 자동 테스트 (H2)

```
gradlew.bat test
```

Oracle, EMS, ERP 없이 실행됩니다. 결과 보고서는 `build/reports/tests/test/index.html`입니다.

- **DB**: H2 메모리 DB를 Oracle 호환 모드로 띄우고, 테스트마다 운영 DDL(`db/STOCK_TRANSFER_DDL.sql`)로 다시 만듭니다. 7.1, 7.2의 테스트 데이터 스크립트도 그대로 실행해 검증합니다.
- **EMS/ERP**: `FakeIfServer`(로컬 HTTP 서버)가 대신 응답합니다. 실패 응답, HTTP 4xx/5xx, 타임아웃을 지정할 수 있습니다.
- **SqlSession**: `TransferTestApplication`이 실제 프로젝트처럼 파라미터를 `p`/`g`로 감쌉니다.

| 테스트 클래스 (`src/test/java/pur/transfer`) | 대상 |
|---|---|
| `NewTransferTest` | 신규이체: 정상, 반려, 재시도, 타임아웃, 중복, 보류, 실행 락 |
| `FollowUpTest` | 후속처리: 반품, 택배 0개, 역이체 실패, 원복 재시도 |
| `ManualRunTest` | 챗봇 이체요청 API: 수신, 선택 실행, 실행 중 안내 |

H2는 Oracle과 완전히 같지 않으므로 운영 반영 전에 실제 Oracle에서 SQL을 확인해야 합니다. 특히 다음은 H2 결과만으로 판단하지 않습니다.

- 여러 서버의 동시 락 선점, 날짜 계산, 실행 계획과 성능
- 빈 문자열을 NULL로 보는 동작, `VARCHAR2` 길이(Oracle 기본은 바이트 기준이라 한글은 더 빨리 초과)
- `MERGE ... USING (SELECT ? ...)`의 파라미터 타입: H2가 추론하지 못해 테스트에서만 `H2ParamTypeInterceptor`로 보완합니다.

---

## 8. 확인이 필요한 가정 사항

- **1번 IF 응답 필드명**: `STOCK_NEW_FCT` 컬럼명과 같다고 가정했습니다.
- **코드 매핑 방식**: 창고 코드(`LOCATION`, `TO_LOCATION`)로 ERP_PLANT를, 사업장 코드(`REQUEST_SITEID`, `TO_SITEID`)로 ERP_SL을 `STOCK_CODE_MAP_MST`에서 각각 조회합니다. 매핑이 없거나 한 코드에 ERP 값이 여러 개면 반려합니다.
- **ERP 응답 키와 성공 코드**: `RESULT_CD`, `RESULT_MSG`가 온다고 가정했습니다.
- **ERP 필드명**: `PI_MATNR`, `PI_TLGO`로 정정했습니다. 이전 정의의 `PI_MANTR`, `PL_TLGO`는 오타로 보고 모두 바꿨습니다. 실제 ERP 규격과 다르면 알려주세요.
- **부분이체 없음**: 전량 이체만 처리합니다. 가용재고가 요청수량보다 적으면 반려합니다. `PI_MENGE`는 요청수량(`TRANS_QTY`)을 그대로 보냅니다.
- **코드 매핑 PK**: `STOCK_CODE_MAP_MST`의 PK는 (`GEMS_LOCATION`, `GEMS_SITEID`, `ERP_PLANT`, `ERP_SL`)입니다. 같은 코드가 여러 행에 있어도 ERP 값이 같으면 1건으로 보고, 값이 다르면 반려합니다.
- **기승인 건 중복 반려**: 승인 완료된 건이 다시 들어오면 반려를 보냅니다. EMS가 같은 OID의 승인을 취소하는지 확인이 필요합니다.
- **날짜 필드 형식**: EMS가 보내는 형식이 확정되지 않아 `yyyyMMdd[HHmm[ss]]`, `yyyy-MM-dd HH:mm:ss[.SSSSSS]`, ISO 8601(시간대 포함)을 모두 받습니다.
- **코드 매핑 키**: `STOCK_CODE_MAP_MST.GEMS_SITEID`는 From 사업장(`REQUEST_SITEID`)과 To 사업장(`TO_SITEID`) 조회에 같이 씁니다. 이름 컬럼(`GEMS_SITEID_NM` 등)은 조회에 쓰지 않습니다. 기존 DB는 배포할 때 `STOCK_CODE_MAP_MST_ALTER_SITEID.sql`로 `GEMS_TO_SITEID`, `GEMS_TO_SITEID_NM`의 이름을 바꿉니다.
- **PROCESS_TYPE_CD**: `STOCK_NEW_FCT`에는 EMS 응답값 대신 Agent가 `NEW_TRANSFER`를 채웁니다.
- **STOCK_PROCESS_FCT.PROCESS_ID FK**: `STOCK_MAPPED_FCT.PROCESS_ID`를 참조하는 것으로 해석했습니다. 그래서 헤더 행을 이력보다 먼저 만듭니다.
- **FOLLOWUP_ID 채번**: EMS가 후속처리 키를 주지 않아 Agent가 `SEQ_STOCK_FOLLOWUP_ID`로 채번합니다.
- **STOCK_NEW_FCT 변경으로 빠진 컬럼**: `DELIVERY_QTY`, `RETURN_QTY`는 `STOCK_FU_FCT`(`YE_DELIVERYQTY`, `YE_RTNQTY`)로 옮겼습니다.
- **2·4번 IF 요청 필드**: 전달받은 요청 필드 목록(PARTREQ_OID, TRANS_QTY, TO_BIN, TO_BASKET, TRANS_COST, TO_SITEID, LOCATION, TRANS_REQBY_NM)을 2번과 4번 IF에 같이 썼습니다. 4번 IF의 TO_BIN은 "변경한 To Bin"이라서 세 번째 자리를 8로 바꾼 값(현재 재고가 있는 Bin)을 보냅니다. 원래 Bin을 보내야 하면 알려주세요.
- **4번 IF 응답 키**: 처리 성공 여부는 `RESULT_CD`, 오류 메시지는 `RESULT_MSG`라고 가정했습니다.
- **3번 IF 요청 키**: 반려사유를 EMS 반려사유 필드명(`TRANS_REJT_REASON`)으로 보냅니다. 이전에는 `REJECT_REASON`이었습니다.
- **ERP 이체 실패 시 반려**: ERP가 실패로 응답하면 반려합니다. 반려하면 다음 실행 때 같은 건이 중복으로 처리되므로, ERP 쪽 문제를 고친 뒤 재처리하려면 이력을 정리해야 합니다.
- **후속처리 반려**: 3번 IF는 PARTREQ_OID 단위라서, 후속처리 반려가 EMS에서 원래 청구 건에 어떻게 반영되는지 확인이 필요합니다.
- **후속처리 1건 기준**: 같은 PARTREQ_OID의 같은 처리유형은 한 번만 처리합니다. 같은 건에서 반품이 여러 번 나뉘어 들어오면(예: 2개, 다음 날 3개) 두 번째부터는 중복으로 처리되지 않습니다. 이런 경우가 있으면 기준을 정해야 합니다.
- **원이체 기준**: ERP 이체가 성공한 신규이체를 원이체로 봅니다. EMS 승인(2번 IF)까지 성공했는지는 보지 않습니다.
- **7번 IF 역이체 구분값**: 역이체도 같은 7번 IF로 From/To만 바꿔 보냅니다. ERP가 별도 구분값(이동유형 등)을 요구하면 추가해야 합니다.

## 9. 미구현 범위

- **실제 Oracle 검증**: 빌드와 H2 자동 테스트(7.3)까지 확인했습니다. 실제 Oracle DB와 EMS/ERP 연동은 확인하지 않았습니다.
