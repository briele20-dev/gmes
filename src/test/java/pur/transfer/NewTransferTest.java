package pur.transfer;

import java.sql.Timestamp;
import java.util.Map;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import static org.assertj.core.api.Assertions.assertThat;
import static pur.transfer.FakeIfServer.*;

/** 신규이체 runTransferProcess */
class NewTransferTest extends AbstractTransferTest {

    private static final String NEW = "NEW_TRANSFER";

    @Test
    @DisplayName("TEST_STOCK_NEW_FCT_EMS.sql 테스트 데이터가 설명대로 처리된다")
    void testScriptData() throws Exception {
        runScript("db/TEST_STOCK_NEW_FCT_EMS.sql");
        ReflectionTestUtils.setField(transferService, "requestListSource", "DB");

        Map<String, Object> s = runTransfer();

        assertThat(s).containsEntry("RESULT", "DONE").containsEntry("TOTAL", 7)
                .containsEntry("EXCLUDED_IN_LIST", 1)   // TEST-006
                .containsEntry("FULL", 1)               // TEST-001
                .containsEntry("REJECT", 3)             // TEST-002, 003, 005
                .containsEntry("SKIP", 2)               // TEST-004 기반려, TEST-001 중복 행
                .containsEntry("ERROR", 0);
        assertThat(IF.requests(ERP)).hasSize(1);
        assertThat(IF.requests(REJECT)).extracting(r -> r.get("PARTREQ_OID"))
                .containsExactly("TEST-002", "TEST-003", "TEST-005");
    }

    @Test
    @DisplayName("정상 : ERP 이체 후 To Bin 세 번째 자리를 8 로 바꿔 승인한다")
    void success() {
        requestList(request("A1"));

        assertThat(runTransfer()).containsEntry("FULL", 1);

        assertThat(steps("A1")).containsExactly("INTAKE:SUCCESS", "STOCK_CHECK:SUCCESS", "ERP_MAPPING:SUCCESS",
                "ERP_TRANSFER:SUCCESS", "GEMS_APPROVAL:SUCCESS");
        Map<String, Object> erp = IF.requests(ERP).get(0);
        assertThat(erp).containsEntry("PI_FWER", "1000").containsEntry("PI_FLGO", "1100")
                .containsEntry("PI_TWER", "1000").containsEntry("PI_TLGO", "1100").containsEntry("PI_MATNR", "MAT-A1");
        assertThat(num(erp.get("PI_MENGE"))).isEqualTo(50);
        Map<String, Object> approve = IF.requests(APPROVE).get(0);
        assertThat(approve).containsEntry("TO_BIN", "TB-01-8-55").containsEntry("TRANS_REQBY_NM", "홍길동");
        assertThat(num(approve.get("TRANS_QTY"))).isEqualTo(50);
        assertThat(IF.requests(REJECT)).isEmpty();
        assertThat(jdbc.queryForObject("SELECT EXEC_TYPE_CD FROM STOCK_NEW_FCT WHERE PARTREQ_OID = 'A1'", String.class))
                .isEqualTo("BATCH");
    }

    @Test
    @DisplayName("EMS 일시 문자열을 DATE 컬럼에 초 단위로(초 미만 버림) 적재하고, 해석할 수 없으면 NULL 로 두고 이체는 계속한다")
    void dateColumns() {
        Map<String, Object> r = request("A1");
        r.put("TRANS_REQ_DT", "2026-11-29 09:00:01.987654");
        r.put("MAXREC_DT", "20261101");
        r.put("TRANS_DT", "미정");
        requestList(r);

        assertThat(runTransfer()).containsEntry("FULL", 1);

        assertThat(jdbc.queryForObject("SELECT TRANS_REQ_DT FROM STOCK_NEW_FCT WHERE PARTREQ_OID = 'A1'", Timestamp.class))
                .isEqualTo(Timestamp.valueOf("2026-11-29 09:00:01"));
        assertThat(jdbc.queryForObject("SELECT MAXREC_DT FROM STOCK_NEW_FCT WHERE PARTREQ_OID = 'A1'", Timestamp.class))
                .isEqualTo(Timestamp.valueOf("2026-11-01 00:00:00"));
        assertThat(count("SELECT COUNT(*) FROM STOCK_NEW_FCT WHERE PARTREQ_OID = 'A1' AND TRANS_DT IS NULL "
                + "AND CREATE_DT IS NOT NULL AND ETL_DT IS NOT NULL")).isEqualTo(1);
    }

    @Test
    @DisplayName("From/To 창고·사업장의 코드와 명을 STOCK_NEW_FCT 에 적재하고, 창고/사업장 코드로 ERP 코드를 매핑한다")
    void locationColumns() {
        jdbc.update("INSERT INTO STOCK_CODE_MAP_MST (GEMS_LOCATION, GEMS_SITEID, ERP_PLANT, ERP_SL) VALUES (?, ?, ?, ?)",
                "WH02", "SL02", "2000", "2100");
        Map<String, Object> r = request("A1");
        r.put("LOCATION_NM", "창고01");
        r.put("REQUEST_SITEID", "SL01");
        r.put("REQUEST_SITEID_NM", "사업장01");
        r.put("TO_LOCATION", "WH02");
        r.put("TO_LOCATION_NM", "창고02");
        r.put("TO_SITEID", "SL02");
        requestList(r);

        assertThat(runTransfer()).containsEntry("FULL", 1);

        assertThat(jdbc.queryForMap("SELECT * FROM STOCK_NEW_FCT WHERE PARTREQ_OID = 'A1'"))
                .containsEntry("LOCATION", "WH01").containsEntry("LOCATION_NM", "창고01")
                .containsEntry("REQUEST_SITEID", "SL01").containsEntry("REQUEST_SITEID_NM", "사업장01")
                .containsEntry("TO_LOCATION", "WH02").containsEntry("TO_LOCATION_NM", "창고02");
        assertThat(IF.requests(ERP).get(0)).containsEntry("PI_FWER", "1000").containsEntry("PI_FLGO", "1100")
                .containsEntry("PI_TWER", "2000").containsEntry("PI_TLGO", "2100");
    }

    @Test
    @DisplayName("IF-2 승인, IF-3 반려 요청의 siteid 는 REQUEST_SITEID(From 사업장)이다")
    void requestSiteidOnApproveAndReject() {
        jdbc.update("INSERT INTO STOCK_CODE_MAP_MST (GEMS_LOCATION, GEMS_SITEID, ERP_PLANT, ERP_SL) VALUES (?, ?, ?, ?)",
                "WH02", "SL02", "2000", "2100");
        Map<String, Object> approved = request("A1");
        approved.put("TO_SITEID", "SL02");
        Map<String, Object> rejected = request("A2");
        rejected.put("TO_SITEID", "SL02");
        rejected.put("CURBAL", 60);     // 가용재고 부족
        requestList(approved, rejected);

        assertThat(runTransfer()).containsEntry("FULL", 1).containsEntry("REJECT", 1);
        assertThat(IF.requests(APPROVE).get(0))
                .containsEntry("siteid", "SL01").containsEntry("TO_SITEID", "SL02");
        assertThat(IF.requests(REJECT).get(0)).containsEntry("siteid", "SL01");
    }

    @Test
    @DisplayName("청구목록이 없으면 NO_DATA 로 끝난다")
    void noData() {
        assertThat(runTransfer()).containsEntry("RESULT", "NO_DATA");
        assertThat(count("SELECT COUNT(*) FROM STOCK_PROCESS_FCT")).isZero();
    }

    @Test
    @DisplayName("가용재고 부족 : 마스터 문구로 반려하고 ERP 는 호출하지 않는다")
    void shortStock() {
        Map<String, Object> r = request("A1");
        r.put("CURBAL", 60);
        requestList(r);

        assertThat(runTransfer()).containsEntry("REJECT", 1);

        assertThat(steps("A1")).containsExactly("INTAKE:SUCCESS", "STOCK_CHECK:REJECTED", "GEMS_REJECT:SUCCESS");
        assertThat(IF.requests(REJECT).get(0))
                .containsEntry("TRANS_REJT_REASON", "가용재고가 요청 수량보다 부족하여 반려합니다.");
        assertThat(IF.requests(ERP)).isEmpty();
    }

    @Test
    @DisplayName("창고는 ERP_PLANT, 사업장은 ERP_SL 을 각각 찾는다 : 조합이 한 행에 없어도 매핑된다")
    void codeMapSeparately() {
        jdbc.update("INSERT INTO STOCK_CODE_MAP_MST (GEMS_LOCATION, GEMS_SITEID, ERP_PLANT, ERP_SL) VALUES (?, ?, ?, ?)",
                "WH02", "SL02", "2000", "2100");
        Map<String, Object> r = request("A1");
        r.put("REQUEST_SITEID", "SL02");
        r.put("TO_LOCATION", "WH02");
        requestList(r);

        assertThat(runTransfer()).containsEntry("FULL", 1);
        assertThat(IF.requests(ERP).get(0)).containsEntry("PI_FWER", "1000").containsEntry("PI_FLGO", "2100")
                .containsEntry("PI_TWER", "2000").containsEntry("PI_TLGO", "1100");
    }

    @Test
    @DisplayName("코드가 비어 있거나 한 창고에 ERP_PLANT 가 여러 개면 반려한다")
    void codeMapBlankOrAmbiguous() {
        jdbc.update("INSERT INTO STOCK_CODE_MAP_MST (GEMS_LOCATION, GEMS_SITEID, ERP_PLANT, ERP_SL) VALUES (?, ?, ?, ?)",
                "WH03", "SL03", "3000", "3100");
        jdbc.update("INSERT INTO STOCK_CODE_MAP_MST (GEMS_LOCATION, GEMS_SITEID, ERP_PLANT, ERP_SL) VALUES (?, ?, ?, ?)",
                "WH03", "SL04", "3001", "3100");
        Map<String, Object> blank = request("A1");
        blank.remove("REQUEST_SITEID");
        Map<String, Object> ambiguous = request("A2");
        ambiguous.put("TO_LOCATION", "WH03");
        requestList(blank, ambiguous);

        assertThat(runTransfer()).containsEntry("REJECT", 2);
        assertThat(steps("A1")).endsWith("ERP_MAPPING:REJECTED", "GEMS_REJECT:SUCCESS");
        assertThat(steps("A2")).endsWith("ERP_MAPPING:REJECTED", "GEMS_REJECT:SUCCESS");
        assertThat(IF.requests(ERP)).isEmpty();
    }

    @Test
    @DisplayName("코드 매핑 없음 : ERP 를 호출하지 않고 반려한다")
    void codeMapMissing() {
        Map<String, Object> r = request("A1");
        r.put("TO_SITEID", "XX99");
        requestList(r);

        assertThat(runTransfer()).containsEntry("REJECT", 1);
        assertThat(steps("A1")).endsWith("ERP_MAPPING:REJECTED", "GEMS_REJECT:SUCCESS");
        assertThat(IF.requests(ERP)).isEmpty();
    }

    @Test
    @DisplayName("ERP 실패 응답코드가 EXTERNAL 로 등록돼 있으면 그 문구로 반려하고, 응답 메시지는 RESULT_MSG 에 남긴다")
    void erpFailExternalMessage() {
        jdbc.update("INSERT INTO STOCK_MSG_MAP_MST (MSG_TYPE_CD, MSG_CD, MSG_TEXT) VALUES ('EXTERNAL', '201', '문구 201')");
        jdbc.update("INSERT INTO STOCK_MSG_MAP_MST (MSG_TYPE_CD, MSG_CD, MSG_TEXT) VALUES ('EXTERNAL', '401', '문구 401')");
        requestList(request("A1"), request("A2"));
        IF.reply(ERP, "201", "원본 메시지");
        IF.replyHttp(ERP, 401, "Unauthorized");

        assertThat(runTransfer()).containsEntry("REJECT", 2);

        assertThat(IF.requests(REJECT)).extracting(r -> r.get("TRANS_REJT_REASON")).containsExactly("문구 201", "문구 401");
        assertThat(jdbc.queryForMap("SELECT RESULT_CD, RESULT_MSG, AGENT_REJT_REASON FROM STOCK_PROCESS_FCT "
                + "WHERE PARTREQ_OID = 'A1' AND STEP_CD = 'ERP_TRANSFER'"))
                .containsEntry("RESULT_CD", "201").containsEntry("RESULT_MSG", "원본 메시지")
                .containsEntry("AGENT_REJT_REASON", "문구 201");
    }

    @Test
    @DisplayName("ERP 실패 응답 : 응답 메시지를 반려사유로 보낸다")
    void erpFailWithMessage() {
        requestList(request("A1"));
        IF.reply(ERP, "E", "자재 잠김");

        assertThat(runTransfer()).containsEntry("REJECT", 1);

        assertThat(steps("A1")).endsWith("ERP_TRANSFER:REJECTED", "GEMS_REJECT:SUCCESS");
        assertThat(IF.requests(REJECT).get(0)).containsEntry("TRANS_REJT_REASON", "자재 잠김");
        Map<String, Object> erpLog = logs("A1", NEW).get(3);
        assertThat(erpLog).containsEntry("AGENT_REJT_REASON", "자재 잠김").containsEntry("AGENT_ERR_CD", null);
    }

    @Test
    @DisplayName("ERP 실패 응답에 메시지가 없으면 메시지 마스터 문구로 반려한다")
    void erpFailWithoutMessage() {
        requestList(request("A1"));
        IF.reply(ERP, "E", null);

        runTransfer();

        assertThat(IF.requests(REJECT).get(0)).containsEntry("TRANS_REJT_REASON", "ERP 재고 이체 실패");
    }

    @Test
    @DisplayName("ERP 4xx 는 거절로 보고 반려한다")
    void erp4xx() {
        requestList(request("A1"));
        IF.replyHttp(ERP, 400, "필수값 오류");

        assertThat(runTransfer()).containsEntry("REJECT", 1);
        assertThat(IF.requests(REJECT).get(0)).containsEntry("TRANS_REJT_REASON", "필수값 오류");
    }

    @Test
    @DisplayName("ERP 5xx 3회 : 반려 없이 재시도하다 ERROR_CONFIRMED 로 끝나고 더 호출하지 않는다")
    void erp5xxUntilConfirmed() {
        requestList(request("A1"));
        for (int i = 0; i < 3; i++) {
            IF.replyHttp(ERP, 503, "점검중");
        }

        assertThat(runTransfer()).containsEntry("ERROR", 1);
        assertThat(lastLog("A1", NEW)).containsEntry("AGENT_ERR_CD", "IF_HTTP_5XX");
        assertThat(runTransfer()).containsEntry("ERROR", 1);
        assertThat(runTransfer()).containsEntry("ERROR_CONFIRMED", 1);
        assertThat(runTransfer()).containsEntry("SKIP", 1);

        assertThat(steps("A1")).endsWith("ERP_TRANSFER:ERROR", "ERP_TRANSFER:ERROR", "ERP_TRANSFER:ERROR_CONFIRMED");
        assertThat(IF.requests(ERP)).hasSize(3);
        assertThat(IF.requests(REJECT)).isEmpty();
    }

    @Test
    @DisplayName("ERP 연결 실패 : ERROR 로 남기고 반려하지 않는다")
    void erpConnectionFail() throws Exception {
        requestList(request("A1"));
        int closedPort;
        try (java.net.ServerSocket s = new java.net.ServerSocket(0)) {
            closedPort = s.getLocalPort();
        }
        ReflectionTestUtils.setField(ifClient, "erpBaseUrl", "http://localhost:" + closedPort);

        assertThat(runTransfer()).containsEntry("ERROR", 1);
        assertThat(lastLog("A1", NEW)).containsEntry("STATUS_CD", "ERROR").containsEntry("AGENT_ERR_CD", "IF_CONN_FAIL");
        assertThat(IF.requests(REJECT)).isEmpty();
    }

    @Test
    @DisplayName("ERP 응답 타임아웃 : UNKNOWN 으로 남기고 다음 실행 때 같은 PROCESS_ID 로 재시도한다")
    void erpTimeoutThenRetry() {
        requestList(request("A1"));
        IF.replyTimeout(ERP);

        assertThat(runTransfer()).containsEntry("UNKNOWN", 1);
        assertThat(lastLog("A1", NEW)).containsEntry("STATUS_CD", "UNKNOWN").containsEntry("AGENT_ERR_CD", "IF_TIMEOUT");

        assertThat(runTransfer()).containsEntry("RESUME", 1);
        assertThat(steps("A1")).endsWith("ERP_TRANSFER:UNKNOWN", "ERP_TRANSFER:SUCCESS", "GEMS_APPROVAL:SUCCESS");
        assertThat(count("SELECT COUNT(DISTINCT PROCESS_ID) FROM STOCK_PROCESS_FCT")).isEqualTo(1);
    }

    @Test
    @DisplayName("EMS 승인 실패 : 다음 실행 때 승인만 재시도하고 ERP 이체는 다시 보내지 않는다")
    void approvalFailThenResume() {
        requestList(request("A1"));
        IF.replyEms(APPROVE, "N", "203", "siteid/userid is required");

        assertThat(runTransfer()).containsEntry("ERROR", 1);
        assertThat(lastLog("A1", NEW)).containsEntry("STEP_CD", "GEMS_APPROVAL").containsEntry("STATUS_CD", "ERROR")
                .containsEntry("RESULT_CD", "203").containsEntry("RESULT_MSG", "siteid/userid is required")
                .containsEntry("AGENT_ERR_CD", "IF_RESULT_FAIL");
        assertThat(runTransfer()).containsEntry("RESUME", 1);
        assertThat(lastLog("A1", NEW)).containsEntry("RESULT_CD", "200").containsEntry("RESULT_MSG", "SUCCESS");

        assertThat(steps("A1")).endsWith("ERP_TRANSFER:SUCCESS", "GEMS_APPROVAL:ERROR", "GEMS_APPROVAL:SUCCESS");
        assertThat(IF.requests(ERP)).hasSize(1);
        assertThat(IF.requests(REJECT)).isEmpty();
    }

    @Test
    @DisplayName("EMS 반려 실패 : 다음 실행 때 처음 반려사유 그대로 반려만 재시도한다")
    void rejectFailThenRetry() {
        requestList(request("A1"));
        IF.reply(ERP, "E", "자재 잠김");
        IF.replyHttp(REJECT, 503, "점검중");

        assertThat(runTransfer()).containsEntry("ERROR", 1);
        assertThat(runTransfer()).containsEntry("RESUME", 1);

        assertThat(IF.requests(ERP)).hasSize(1);
        assertThat(IF.requests(REJECT)).hasSize(2).extracting(r -> r.get("TRANS_REJT_REASON"))
                .containsExactly("자재 잠김", "자재 잠김");
    }

    @Test
    @DisplayName("EMS 반려 실패 응답(IF_SUCYN = N) : 응답코드와 메시지를 저장하고 다음 실행 때 재시도한다")
    void rejectFailResponse() {
        requestList(request("A1"));
        IF.reply(ERP, "E", "자재 잠김");
        IF.replyEms(REJECT, "N", "203", "siteid/userid is required");

        assertThat(runTransfer()).containsEntry("ERROR", 1);
        assertThat(lastLog("A1", NEW)).containsEntry("STEP_CD", "GEMS_REJECT").containsEntry("STATUS_CD", "ERROR")
                .containsEntry("RESULT_CD", "203").containsEntry("RESULT_MSG", "siteid/userid is required")
                .containsEntry("AGENT_ERR_CD", "IF_RESULT_FAIL");
        assertThat(runTransfer()).containsEntry("RESUME", 1);
    }

    @Test
    @DisplayName("EMS 승인 HTTP 4xx : 본문의 code, message 를 저장한다")
    void approvalHttp4xxBody() {
        requestList(request("A1"));
        IF.replyBody(APPROVE, 400, FakeIfServer.emsBody("N", "203", "siteid/userid is required"));

        assertThat(runTransfer()).containsEntry("ERROR", 1);
        assertThat(lastLog("A1", NEW)).containsEntry("STATUS_CD", "ERROR").containsEntry("RESULT_CD", "203")
                .containsEntry("RESULT_MSG", "siteid/userid is required").containsEntry("AGENT_ERR_CD", "IF_HTTP_4XX");
    }

    @Test
    @DisplayName("EMS 승인 응답에 IF_SUCYN 이 없으면 성공으로 처리하지 않는다")
    void approvalWithoutSucyn() {
        requestList(request("A1"));
        IF.replyBody(APPROVE, 200, new java.util.HashMap<String, Object>());

        assertThat(runTransfer()).containsEntry("ERROR", 1);
        assertThat(lastLog("A1", NEW)).containsEntry("STEP_CD", "GEMS_APPROVAL").containsEntry("STATUS_CD", "ERROR");
        assertThat((String) lastLog("A1", NEW).get("RESULT_MSG")).contains("IF_SUCYN 없음");
    }

    @Test
    @DisplayName("완료된 건이 다시 오면 중복으로 반려한다")
    void duplicateAfterDone() {
        requestList(request("A1"));
        runTransfer();

        assertThat(runTransfer()).containsEntry("DUPLICATE", 1);
        assertThat(IF.requests(ERP)).hasSize(1);
        assertThat(IF.requests(REJECT).get(0)).containsEntry("TRANS_REJT_REASON", "중복 이체 청구");
    }

    @Test
    @DisplayName("같은 청구 내용이 다른 OID 로 다시 오면 처리에서 제외한다")
    void alreadyReceivedGroupKey() {
        requestList(request("A1"));
        runTransfer();
        Map<String, Object> same = request("A1");
        same.put("PARTREQ_OID", "A2");
        requestList(same);

        assertThat(runTransfer()).containsEntry("EXCLUDED_RECEIVED", 1).containsEntry("FULL", 0);
        assertThat(IF.requests(ERP)).hasSize(1);
    }

    @Test
    @DisplayName("ERP 이체가 IN_PROGRESS 로 남은 건은 이중 이체를 막기 위해 보류한다")
    void holdWhenErpInProgress() {
        requestList(request("A1"));
        runTransfer();
        jdbc.update("DELETE FROM STOCK_PROCESS_FCT WHERE STEP_CD = 'GEMS_APPROVAL'");
        jdbc.update("UPDATE STOCK_PROCESS_FCT SET STATUS_CD = 'IN_PROGRESS' WHERE STEP_CD = 'ERP_TRANSFER'");

        assertThat(runTransfer()).containsEntry("HOLD", 1);
        assertThat(IF.requests(ERP)).hasSize(1);
    }

    @Test
    @DisplayName("INTAKE 적재 실패 : 이력을 남기고, 데이터가 고쳐지면 다음 실행 때 처리한다")
    void intakeErrorThenRecover() {
        Map<String, Object> bad = request("A1");
        bad.put("TO_BASKET", "X".repeat(51));
        requestList(bad, request("A2"));

        assertThat(runTransfer()).containsEntry("ERROR", 1).containsEntry("FULL", 1);
        assertThat(lastLog("A1", NEW)).containsEntry("STEP_CD", "INTAKE").containsEntry("AGENT_ERR_CD", "INTAKE_FAIL");

        requestList(request("A1"));
        assertThat(runTransfer()).containsEntry("FULL", 1);
    }

    @Test
    @DisplayName("실행 락 : 실행 중이면 ALREADY_RUNNING, 만료된 락은 넘겨받고, 끝나면 해제한다")
    void lock() {
        requestList(request("A1"));
        jdbc.update("UPDATE STOCK_AGENT_LOCK SET RUN_TOKEN = 'other', EXEC_TYPE_CD = 'MANUAL', START_DT = SYSDATE, "
                + "EXPIRE_DT = SYSDATE + 1 WHERE LOCK_NM = 'TRANSFER_NEW'");
        assertThat(runTransfer()).containsEntry("RESULT", "ALREADY_RUNNING").containsEntry("RUNNING_EXEC_TYPE", "MANUAL");
        assertThat(IF.requests(REQUEST_LIST)).isEmpty();

        jdbc.update("UPDATE STOCK_AGENT_LOCK SET EXPIRE_DT = SYSDATE - 1 WHERE LOCK_NM = 'TRANSFER_NEW'");
        assertThat(runTransfer()).containsEntry("FULL", 1);
        assertThat(count("SELECT COUNT(*) FROM STOCK_AGENT_LOCK WHERE RUN_TOKEN IS NOT NULL")).isZero();
    }
}
