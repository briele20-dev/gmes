package pur.transfer;

import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import javax.sql.DataSource;

import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.core.io.ClassPathResource;
import org.springframework.core.io.support.EncodedResource;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.init.ScriptUtils;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.client.RestTemplate;

/**
 * 재고이체 테스트 공통 : H2(Oracle 호환 모드) + 가짜 EMS/ERP 서버.
 * 테스트마다 DB 를 비우고 운영 DDL(db/STOCK_TRANSFER_DDL.sql)로 다시 만든다.
 */
@SpringBootTest(classes = TransferTestApplication.class)
abstract class AbstractTransferTest {

    /** 운영은 30초. 타임아웃 테스트를 빨리 끝내려고 줄인다 */
    static final int READ_TIMEOUT_MS = 700;

    static final FakeIfServer IF = new FakeIfServer();

    @DynamicPropertySource
    static void ifUrls(DynamicPropertyRegistry registry) {
        registry.add("transfer.if.ems.base-url", IF::baseUrl);
        registry.add("transfer.if.erp.base-url", IF::baseUrl);
    }

    @Autowired
    DataSource dataSource;
    @Autowired
    JdbcTemplate jdbc;
    @Autowired
    TransferIfClient ifClient;
    @Autowired
    TransferService transferService;
    @Autowired
    TransferFollowUpService followUpService;

    @BeforeEach
    void resetAll() throws Exception {
        IF.reset();
        ReflectionTestUtils.setField(ifClient, "erpBaseUrl", IF.baseUrl());
        ReflectionTestUtils.setField(transferService, "requestListSource", "IF");
        ReflectionTestUtils.setField(followUpService, "followUpSource", "IF");
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(2_000);
        factory.setReadTimeout(READ_TIMEOUT_MS);
        ((RestTemplate) ReflectionTestUtils.getField(ifClient, "restTemplate")).setRequestFactory(factory);

        try (Connection con = dataSource.getConnection(); Statement st = con.createStatement()) {
            st.execute("DROP ALL OBJECTS");
        }
        runScript("db/STOCK_TRANSFER_DDL.sql");
        jdbc.update("INSERT INTO STOCK_CODE_MAP_MST (GEMS_LOCATION, GEMS_TO_SITEID, ERP_PLANT, ERP_SL) VALUES (?, ?, ?, ?)",
                "WH01", "SL01", "1000", "1100");
    }

    void runScript(String path) throws Exception {
        try (Connection con = dataSource.getConnection()) {
            ScriptUtils.executeSqlScript(con, new EncodedResource(new ClassPathResource(path), StandardCharsets.UTF_8));
        }
    }

    /* ---------------- 실행 ---------------- */

    Map<String, Object> runTransfer() {
        return transferService.runTransferProcess(TransferConst.EXEC_TYPE_BATCH);
    }

    Map<String, Object> runFollowUp() {
        return followUpService.runFollowUpProcess(TransferConst.EXEC_TYPE_BATCH);
    }

    /* ---------------- 테스트 데이터 ---------------- */

    /** 정상 청구 1건 (가용 80, 요청 50). groupKey 는 OID 마다 다르다 */
    static Map<String, Object> request(String oid) {
        Map<String, Object> r = new HashMap<String, Object>();
        r.put("PARTREQ_OID", oid);
        r.put("LOCATION", "WH01");
        r.put("REQUEST_SITEID", "SL01");
        r.put("ITEMNUM", "MAT-" + oid);
        r.put("CURBAL", 100);
        r.put("LINE_INV", 20);
        r.put("TO_LOCATION", "WH01");
        r.put("TO_SITEID", "SL01");
        r.put("TRANS_QTY", 50);
        r.put("TO_BIN", "TB-01-1-55");
        r.put("TO_BASKET", "BK-1");
        r.put("TRANS_COST", 1500.5);
        r.put("REQNUM", "REQ-" + oid);
        r.put("WONO", "WO-" + oid);
        r.put("TRANS_REQBY_NM", "홍길동");
        return r;
    }

    @SafeVarargs
    static void requestList(Map<String, Object>... rows) {
        IF.list(FakeIfServer.REQUEST_LIST, Arrays.asList(rows));
    }

    /** 후속처리 대상 1건 (수량 null 가능) */
    static Map<String, Object> followUp(String oid, Object deliveryQty, Object returnQty) {
        Map<String, Object> r = new HashMap<String, Object>();
        r.put("PARTREQ_OID", oid);
        r.put("YE_REQQTY", 50);
        r.put("YE_DELIVERYQTY", deliveryQty);
        r.put("YE_RTNQTY", returnQty);
        return r;
    }

    @SafeVarargs
    static void followUpList(Map<String, Object>... rows) {
        IF.list(FakeIfServer.FOLLOW_UP, Arrays.asList(rows));
    }

    /* ---------------- 조회 ---------------- */

    /** 이력을 "STEP_CD:STATUS_CD" 목록으로 (LOG_ID 순) */
    List<String> steps(String oid, String processType) {
        List<String> res = new ArrayList<String>();
        for (Map<String, Object> r : logs(oid, processType)) {
            res.add(r.get("STEP_CD") + ":" + r.get("STATUS_CD"));
        }
        return res;
    }

    List<String> steps(String oid) {
        return steps(oid, "NEW_TRANSFER");
    }

    List<Map<String, Object>> logs(String oid, String processType) {
        return jdbc.queryForList("SELECT * FROM STOCK_PROCESS_FCT WHERE PARTREQ_OID = ? AND PROCESS_TYPE_CD = ? ORDER BY LOG_ID",
                oid, processType);
    }

    Map<String, Object> lastLog(String oid, String processType) {
        List<Map<String, Object>> all = logs(oid, processType);
        return all.get(all.size() - 1);
    }

    int count(String sql, Object... args) {
        return jdbc.queryForObject(sql, Integer.class, args);
    }

    static double num(Object v) {
        return Double.parseDouble(String.valueOf(v));
    }
}
