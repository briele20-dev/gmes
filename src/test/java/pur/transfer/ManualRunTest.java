package pur.transfer;

import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import static org.assertj.core.api.Assertions.assertThat;
import static pur.transfer.FakeIfServer.*;

/** 챗봇 이체요청 API (수신 / 실행) */
class ManualRunTest extends AbstractTransferTest {

    @Autowired
    private TransferManualService manualService;

    private Map<String, Object> execute(String... oids) {
        Map<String, Object> req = new HashMap<String, Object>();
        req.put("request_id", "R1");
        req.put("partreq_oids", Arrays.asList(oids));
        return manualService.handle(req);
    }

    @SuppressWarnings("unchecked")
    private static String itemResult(Map<String, Object> res, String oid) {
        for (Map<String, Object> i : (List<Map<String, Object>>) res.get("items")) {
            if (oid.equals(i.get("partreq_oid"))) {
                return (String) i.get("result");
            }
        }
        return null;
    }

    /** 백그라운드 처리가 끝나 락이 풀릴 때까지 기다린다 */
    private void awaitDone() throws InterruptedException {
        long limit = System.currentTimeMillis() + 10_000;
        while (count("SELECT COUNT(*) FROM STOCK_AGENT_LOCK WHERE RUN_TOKEN IS NOT NULL") > 0) {
            assertThat(System.currentTimeMillis()).as("백그라운드 처리 대기 시간").isLessThan(limit);
            Thread.sleep(50);
        }
    }

    @Test
    @DisplayName("수신 후 요청한 건만 실행하고, 나머지는 다음 배치가 처리한다")
    void receiveExecuteThenBatch() throws Exception {
        requestList(request("A1"), request("A2"));

        assertThat(manualService.handle(null)).containsEntry("mode", "RECEIVE")
                .containsEntry("result", "SUCCESS").containsEntry("loaded_count", 2);
        assertThat(steps("A1")).containsExactly("INTAKE:PENDING");
        assertThat(manualService.handle(null)).as("다시 수신해도 중복 저장하지 않는다").containsEntry("loaded_count", 0);

        Map<String, Object> res = execute("A1", "NONE");
        awaitDone();
        assertThat(res).containsEntry("result", "PARTIAL");
        assertThat(itemResult(res, "A1")).isEqualTo("EXECUTED");
        assertThat(itemResult(res, "NONE")).isEqualTo("NOT_FOUND");
        assertThat(steps("A1")).startsWith("INTAKE:SUCCESS").endsWith("GEMS_APPROVAL:SUCCESS");
        assertThat(steps("A2")).containsExactly("INTAKE:PENDING");

        assertThat(itemResult(execute("A1"), "A1")).isEqualTo("COMPLETED");

        requestList(request("A2"));
        assertThat(runTransfer()).containsEntry("FULL", 1);
        assertThat(jdbc.queryForList("SELECT EXEC_TYPE_CD FROM STOCK_NEW_FCT ORDER BY PARTREQ_OID", String.class))
                .containsExactly("MANUAL", "BATCH");
    }

    @Test
    @DisplayName("다른 실행이 진행 중이면 실행하지 않고 안내한다")
    void busy() {
        requestList(request("A1"));
        jdbc.update("UPDATE STOCK_AGENT_LOCK SET RUN_TOKEN = 'other', EXPIRE_DT = SYSDATE + 1 WHERE LOCK_NM = 'TRANSFER_NEW'");

        Map<String, Object> res = execute("A1");
        assertThat(res).containsEntry("result", "FAIL");
        assertThat(itemResult(res, "A1")).isEqualTo("ALREADY_RUNNING");
        assertThat(manualService.handle(null)).containsEntry("result", "FAIL");
        assertThat(IF.requests(ERP)).isEmpty();
    }
}
