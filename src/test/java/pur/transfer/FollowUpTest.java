package pur.transfer;

import java.sql.Timestamp;
import java.util.Map;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import static org.assertj.core.api.Assertions.assertThat;
import static pur.transfer.FakeIfServer.*;

/** 후속처리(반품, 택배 0개) runFollowUpProcess */
class FollowUpTest extends AbstractTransferTest {

    /** 원이체 50개를 완료해 둔다. From/To 가 뒤바뀌는지 보려고 To 쪽 ERP 코드를 다르게 둔다 */
    private void originalDone(String oid) {
        jdbc.update("INSERT INTO STOCK_CODE_MAP_MST (GEMS_LOCATION, GEMS_SITEID, ERP_PLANT, ERP_SL) VALUES (?, ?, ?, ?)",
                "WH02", "SL02", "2000", "2100");
        Map<String, Object> r = request(oid);
        r.put("TO_LOCATION", "WH02");
        r.put("TO_SITEID", "SL02");
        requestList(r);
        assertThat(runTransfer()).containsEntry("FULL", 1);
        IF.reset();
    }

    @Test
    @DisplayName("TEST_STOCK_FU_FCT_EMS.sql 테스트 데이터가 설명대로 처리된다")
    void testScriptData() throws Exception {
        runScript("db/TEST_STOCK_FU_FCT_EMS.sql");
        ReflectionTestUtils.setField(followUpService, "followUpSource", "DB");

        Map<String, Object> s = runFollowUp();

        assertThat(s).containsEntry("RESULT", "DONE").containsEntry("TOTAL", 6)
                .containsEntry("RESTORED", 2)   // TEST-FU-001, 002
                .containsEntry("REJECT", 2)     // TEST-FU-003, 004
                .containsEntry("SKIP", 2)       // TEST-FU-005, TEST-FU-002 중복 행
                .containsEntry("ERROR", 0);
        assertThat(steps("TEST-FU-003", "RETURN")).endsWith("ERP_MAPPING:REJECTED");
        assertThat(steps("TEST-FU-004", "RETURN")).endsWith("ORIGINAL_TRANSFER_CHECK:REJECTED");
        assertThat(IF.requests(REJECT)).as("후속처리는 EMS 로 반려를 보내지 않는다").isEmpty();
    }

    @Test
    @DisplayName("EMS 일시 문자열을 DATE 컬럼에 적재하고, 해석할 수 없으면 NULL 로 두고 계속 처리한다")
    void dateColumns() {
        originalDone("A1");
        Map<String, Object> r = followUp("A1", 50, 10);
        r.put("TRANS_COMP_DT", "20261201100000");
        r.put("YE_DELIVERY_DT", "미정");
        followUpList(r);

        assertThat(runFollowUp()).containsEntry("RESTORED", 1);

        assertThat(jdbc.queryForObject("SELECT TRANS_COMP_DT FROM STOCK_FU_FCT WHERE PARTREQ_OID = 'A1'", Timestamp.class))
                .isEqualTo(Timestamp.valueOf("2026-12-01 10:00:00"));
        assertThat(count("SELECT COUNT(*) FROM STOCK_FU_FCT WHERE PARTREQ_OID = 'A1' AND YE_DELIVERY_DT IS NULL")).isEqualTo(1);
    }

    @Test
    @DisplayName("반품 : From/To 를 바꿔 반품수량만 역이체하고 원복한다")
    void returnPart() {
        originalDone("A1");
        followUpList(followUp("A1", 50, 10));

        assertThat(runFollowUp()).containsEntry("RESTORED", 1);

        assertThat(steps("A1", "RETURN")).containsExactly("INTAKE:SUCCESS", "ORIGINAL_TRANSFER_CHECK:SUCCESS",
                "ERP_MAPPING:SUCCESS", "ERP_TRANSFER:SUCCESS", "GEMS_RESTORE:SUCCESS");
        Map<String, Object> erp = IF.requests(ERP).get(0);
        assertThat(erp).containsEntry("PI_FWER", "2000").containsEntry("PI_FLGO", "2100")
                .containsEntry("PI_TWER", "1000").containsEntry("PI_TLGO", "1100");
        assertThat(num(erp.get("PI_MENGE"))).isEqualTo(10);
        Map<String, Object> restore = IF.requests(RESTORE).get(0);
        assertThat(restore).containsEntry("TO_BIN", "TB-01-8-55");
        assertThat(num(restore.get("TRANS_QTY"))).isEqualTo(10);
        Map<String, Object> fact = jdbc.queryForMap("SELECT * FROM STOCK_RESTORE_FCT WHERE PARTREQ_OID = 'A1'");
        assertThat(fact).containsEntry("TO_BIN", "TB-01-8-55").containsEntry("TO_SITEID", "SL01");
        assertThat(num(fact.get("TRANS_QTY"))).isEqualTo(10);
    }

    @Test
    @DisplayName("원이체에 REQUEST_SITEID 가 없으면(컬럼 추가 전 적재분) TO_SITEID 를 NULL 로 저장하고 원복은 계속한다")
    void restoreWithoutRequestSiteid() {
        originalDone("A1");
        jdbc.update("UPDATE STOCK_NEW_FCT SET REQUEST_SITEID = NULL WHERE PARTREQ_OID = 'A1'");
        followUpList(followUp("A1", 50, 10));

        assertThat(runFollowUp()).containsEntry("RESTORED", 1);
        assertThat(IF.requests(RESTORE)).hasSize(1);
        assertThat(count("SELECT COUNT(*) FROM STOCK_RESTORE_FCT WHERE PARTREQ_OID = 'A1' AND TO_SITEID IS NULL")).isEqualTo(1);
    }

    @Test
    @DisplayName("택배 0개 : 원이체 수량 전부를 역이체하고, 다시 와도 한 번만 처리한다")
    void zeroDelivery() {
        originalDone("A1");
        followUpList(followUp("A1", 0, null));

        assertThat(runFollowUp()).containsEntry("RESTORED", 1);
        assertThat(num(IF.requests(ERP).get(0).get("PI_MENGE"))).isEqualTo(50);

        assertThat(runFollowUp()).containsEntry("DUPLICATE", 1);
        assertThat(IF.requests(ERP)).hasSize(1);
    }

    @Test
    @DisplayName("역이체 실패 응답 : 이력에만 반려를 남기고 원복하지 않는다")
    void reverseFail() {
        originalDone("A1");
        followUpList(followUp("A1", 50, 10));
        IF.reply(ERP, "E", null);

        assertThat(runFollowUp()).containsEntry("REJECT", 1);

        assertThat(lastLog("A1", "RETURN")).containsEntry("STEP_CD", "ERP_TRANSFER")
                .containsEntry("STATUS_CD", "REJECTED").containsEntry("AGENT_REJT_REASON", "ERP 재고 역이체 실패");
        assertThat(IF.requests(RESTORE)).isEmpty();
        assertThat(IF.requests(REJECT)).isEmpty();
        assertThat(count("SELECT COUNT(*) FROM STOCK_RESTORE_FCT")).isZero();
    }

    @Test
    @DisplayName("역이체 타임아웃 : 다음 실행 때 같은 건을 재시도한다")
    void reverseTimeoutThenRetry() {
        originalDone("A1");
        followUpList(followUp("A1", 50, 10));
        IF.replyTimeout(ERP);

        assertThat(runFollowUp()).containsEntry("UNKNOWN", 1);
        assertThat(runFollowUp()).containsEntry("RESUME", 1);

        assertThat(steps("A1", "RETURN")).endsWith("ERP_TRANSFER:UNKNOWN", "ERP_TRANSFER:SUCCESS", "GEMS_RESTORE:SUCCESS");
        assertThat(count("SELECT COUNT(*) FROM STOCK_FU_FCT")).isEqualTo(1);
    }

    @Test
    @DisplayName("원복 실패 : 원복만 재시도하고 3회 실패하면 ERROR_CONFIRMED 로 끝난다")
    void restoreFailUntilConfirmed() {
        originalDone("A1");
        followUpList(followUp("A1", 50, 10));
        for (int i = 0; i < 3; i++) {
            IF.replyEms(RESTORE, "N", "203", "siteid/userid is required");
        }

        assertThat(runFollowUp()).containsEntry("ERROR", 1);
        assertThat(lastLog("A1", "RETURN")).containsEntry("STEP_CD", "GEMS_RESTORE").containsEntry("STATUS_CD", "ERROR")
                .containsEntry("RESULT_CD", "203").containsEntry("RESULT_MSG", "siteid/userid is required")
                .containsEntry("AGENT_ERR_CD", "IF_RESULT_FAIL");
        assertThat(runFollowUp()).containsEntry("ERROR", 1);
        assertThat(runFollowUp()).containsEntry("ERROR_CONFIRMED", 1);
        assertThat(runFollowUp()).containsEntry("SKIP", 1);

        assertThat(IF.requests(ERP)).hasSize(1);
        assertThat(IF.requests(RESTORE)).hasSize(3);
    }

    @Test
    @DisplayName("원복 팩트 적재 실패 : 원복 요청을 보류하고, 다음 실행 때 적재부터 다시 한다")
    void restoreFactFailThenRecover() {
        originalDone("A1");
        followUpList(followUp("A1", 50, 10));
        jdbc.execute("ALTER TABLE STOCK_RESTORE_FCT RENAME TO STOCK_RESTORE_FCT_X");

        assertThat(runFollowUp()).containsEntry("ERROR", 1);
        assertThat(IF.requests(RESTORE)).isEmpty();

        jdbc.execute("ALTER TABLE STOCK_RESTORE_FCT_X RENAME TO STOCK_RESTORE_FCT");
        assertThat(runFollowUp()).containsEntry("RESUME", 1);
        assertThat(IF.requests(ERP)).hasSize(1);
        assertThat(IF.requests(RESTORE)).hasSize(1);
        assertThat(count("SELECT COUNT(*) FROM STOCK_RESTORE_FCT")).isEqualTo(1);
    }
}
