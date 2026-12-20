package pur.transfer;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TimeZone;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ThreadFactory;

import jakarta.annotation.PreDestroy;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import static pur.transfer.TransferConst.*;
import static pur.transfer.TransferUtils.*;

/**
 * 챗봇 이체요청 API (EXEC_TYPE_MANUAL). 하나의 API 를 partreq_oids 유무에 따라 분기한다.
 *
 * <pre>
 * 수신 (partreq_oids 없음) : IF-1 청구목록을 받아 중복 검증 후 STOCK_PROCESS_FCT 에 INTAKE / PENDING 으로 저장
 * 실행 (partreq_oids 있음) : 요청한 건만 이체 처리 (비동기). 나머지 PENDING 건은 다음 배치에서 처리
 *     요청 건별 분류 : 처리중(ALREADY_RUNNING) / 완료(COMPLETED) / 반려(REJECTED) / 오류(ERROR) 는 실행 불가
 * </pre>
 *
 * 수신, 실행 모두 신규이체 실행 락(LOCK_TRANSFER)을 잡는다. 배치나 다른 챗봇 요청이 실행 중이면 바로 돌려보낸다.
 * 실행은 락을 잡고 요청 건을 확인한 뒤 즉시 응답하고, 이체 처리는 백그라운드 스레드에서 하며 락도 그 스레드가 해제한다.
 */
@Service
public class TransferManualService {

    private static final Logger LOG = LoggerFactory.getLogger(TransferManualService.class);

    private static final String MSG_BUSY_RECEIVE = "현재 이체 처리가 진행 중이라 청구목록을 수신할 수 없습니다. 잠시 후 다시 요청해 주세요.";
    private static final String MSG_BUSY_EXECUTE = "현재 이체 처리가 진행 중이라 즉시 실행이 불가합니다. 잠시 후 다시 요청해 주세요.";
    private static final String MSG_LIST_FAIL    = "이체 청구목록 조회 중 오류가 발생했습니다. 잠시 후 다시 요청해 주세요.";

    @Autowired
    private TransferService transferService;

    @Autowired
    private TransferRepository repository;

    @Autowired
    private TransferLockSupport lockSupport;

    @Autowired
    private TransferStepSupport step;

    /** 락을 잡은 실행은 한 번에 하나이므로 스레드 1개면 충분하다 */
    private final ExecutorService executor = Executors.newSingleThreadExecutor(new ThreadFactory() {
        public Thread newThread(Runnable r) {
            Thread t = new Thread(r, "transfer-manual-exec");
            t.setDaemon(true);
            return t;
        }
    });

    @PreDestroy
    public void shutdown() {
        executor.shutdown();
    }

    /** API 진입점 : partreq_oids 가 없거나 비어 있으면 수신, 있으면 실행 */
    public Map<String, Object> handle(Map<String, Object> request) {
        String requestId = request == null ? null : str(request.get("request_id"));
        String requestedBy = request == null ? null : str(request.get("requested_by"));
        Set<String> oids = partreqOidsOf(request);
        if (oids.isEmpty()) {
            LOG.info("[MANUAL] 수신 요청 request_id={}, requested_by={}", requestId, requestedBy);
            return receive();
        }
        LOG.info("[MANUAL] 실행 요청 request_id={}, requested_by={}, partreq_oids={}", requestId, requestedBy, oids);
        return execute(requestId, oids);
    }

    /* =====================================================================
     * 수신
     * ===================================================================== */
    Map<String, Object> receive() {
        Map<String, Object> res = new LinkedHashMap<String, Object>();
        res.put("mode", MODE_RECEIVE);
        String token = lockSupport.tryAcquire(LOCK_TRANSFER, EXEC_TYPE_MANUAL);
        if (token == null) {
            return receiveResult(res, API_FAIL, 0, MSG_BUSY_RECEIVE);
        }
        try {
            Map<String, Object> summary = transferService.newSummary();
            List<Map<String, Object>> list = transferService.fetchNewRequests(summary);
            int loaded = 0;
            if (list != null) {
                for (Map<String, Object> item : list) {
                    if (!lockSupport.renew(LOCK_TRANSFER, token)) {
                        LOG.error("[MANUAL] 실행 락을 잃어 수신을 중단합니다. 적재 {}건", loaded);
                        return receiveResult(res, API_FAIL, loaded, "수신 중 실행 락을 잃어 중단되었습니다. 다시 요청해 주세요.");
                    }
                    if (transferService.receivePending(item)) {
                        loaded++;
                    }
                }
            }
            LOG.info("[MANUAL] 수신 완료 적재={}건, 요약={}", loaded, summary);
            return receiveResult(res, API_SUCCESS, loaded, "신규 청구 " + loaded + "건 적재 완료");
        } catch (RuntimeException e) {
            LOG.error("[MANUAL] 수신 실패", e);
            return receiveResult(res, API_FAIL, 0, MSG_LIST_FAIL);
        } finally {
            lockSupport.release(LOCK_TRANSFER, token);
        }
    }

    private Map<String, Object> receiveResult(Map<String, Object> res, String result, int loaded, String message) {
        res.put("result", result);
        res.put("loaded_count", loaded);
        res.put("loaded_at", nowIso());
        res.put("message", message);
        return res;
    }

    /* =====================================================================
     * 실행
     * ===================================================================== */
    Map<String, Object> execute(String requestId, Set<String> oids) {
        List<Map<String, Object>> items = new ArrayList<Map<String, Object>>();
        String token = lockSupport.tryAcquire(LOCK_TRANSFER, EXEC_TYPE_MANUAL);
        if (token == null) {
            // 다른 실행(배치, 다른 챗봇 요청)이 처리 중 : 요청한 건 모두 처리중으로 안내
            for (String oid : oids) {
                items.add(item(oid, ITEM_ALREADY_RUNNING));
            }
            return executeResult(requestId, API_FAIL, items, MSG_BUSY_EXECUTE);
        }
        boolean handedOver = false;   // 락 해제를 백그라운드 작업에 넘겼는지
        try {
            Map<String, Object> summary = transferService.newSummary();
            List<Map<String, Object>> list = transferService.fetchNewRequests(summary);   // 최신 재고로 처리하도록 지금 조회
            Set<String> listed = new LinkedHashSet<String>();
            if (list != null) {
                for (Map<String, Object> row : list) {
                    listed.add(str(row.get(PARTREQ_OID)));
                }
            }

            Set<String> execOids = new LinkedHashSet<String>();
            for (String oid : oids) {
                String code = classify(oid, listed.contains(oid));
                if (ITEM_EXECUTED.equals(code)) {
                    execOids.add(oid);
                }
                items.add(item(oid, code));
            }
            if (execOids.isEmpty()) {
                return executeResult(requestId, API_FAIL, items, "");
            }

            final List<Map<String, Object>> runList = list;
            final Set<String> runOids = execOids;
            final String runToken = token;
            final Map<String, Object> runSummary = summary;
            executor.submit(new Runnable() {
                public void run() {
                    try {
                        Map<String, Object> done = transferService.processRequests(
                                EXEC_TYPE_MANUAL, runList, runOids, runToken, runSummary);
                        LOG.info("[MANUAL] 실행 완료 요청={}, 결과={}", runOids, done);
                    } catch (RuntimeException e) {
                        LOG.error("[MANUAL] 실행 중 오류 요청={}", runOids, e);
                    } finally {
                        lockSupport.release(LOCK_TRANSFER, runToken);
                    }
                }
            });
            handedOver = true;

            String result = execOids.size() == oids.size() ? API_SUCCESS : API_PARTIAL;
            return executeResult(requestId, result, items, "");
        } catch (RuntimeException e) {
            LOG.error("[MANUAL] 실행 요청 처리 실패 {}", oids, e);
            return executeResult(requestId, API_FAIL, new ArrayList<Map<String, Object>>(), MSG_LIST_FAIL);
        } finally {
            if (!handedOver) {
                lockSupport.release(LOCK_TRANSFER, token);
            }
        }
    }

    /**
     * 요청 건 1개의 실행 가능 여부 분류 (우선순위 순).
     * 완료 > 반려 > 오류 > 처리중 > (PENDING 이거나 이력 없음 + 현재 목록에 있음 = 실행 대상) > 찾을 수 없음
     */
    String classify(String oid, boolean inList) {
        Map<String, Object> prior = repository.selectPriorState(oid, PROCESS_TYPE_NEW_TRANSFER);
        if (toInt(prior.get("APPROVAL_DONE_CNT")) > 0) {
            return ITEM_COMPLETED;
        }
        if (toInt(prior.get("REJECT_CNT")) > 0 || toInt(prior.get("REJECTED_CNT")) > 0) {
            return ITEM_REJECTED;
        }
        if (toInt(prior.get("ERROR_CNT")) > 0 || toInt(prior.get("CONFIRMED_CNT")) > 0) {
            return ITEM_ERROR;
        }
        boolean pending = toInt(prior.get("PENDING_CNT")) > 0;
        if (!pending && toInt(prior.get("TOTAL_CNT")) > 0) {
            return ITEM_ALREADY_RUNNING;   // ERP 이체 중/승인 대기 등 이미 진행 중인 건
        }
        return inList ? ITEM_EXECUTED : ITEM_NOT_FOUND;
    }

    private Map<String, Object> item(String oid, String code) {
        Map<String, Object> m = new LinkedHashMap<String, Object>();
        m.put("partreq_oid", oid);
        m.put("result", code);
        m.put("message", step.message(MSG_TYPE_MANUAL, code, defaultMessage(code)));
        return m;
    }

    private static String defaultMessage(String code) {
        if (ITEM_EXECUTED.equals(code))        return DEFAULT_MSG_ITEM_EXECUTED;
        if (ITEM_ALREADY_RUNNING.equals(code)) return DEFAULT_MSG_ITEM_ALREADY_RUNNING;
        if (ITEM_COMPLETED.equals(code))       return DEFAULT_MSG_ITEM_COMPLETED;
        if (ITEM_REJECTED.equals(code))        return DEFAULT_MSG_ITEM_REJECTED;
        if (ITEM_ERROR.equals(code))           return DEFAULT_MSG_ITEM_ERROR;
        return DEFAULT_MSG_ITEM_NOT_FOUND;
    }

    private Map<String, Object> executeResult(String requestId, String result, List<Map<String, Object>> items,
                                              String message) {
        Map<String, Object> res = new LinkedHashMap<String, Object>();
        res.put("mode", MODE_EXECUTE);
        res.put("request_id", requestId);
        res.put("result", result);
        res.put("items", items);
        res.put("message", message);
        return res;
    }

    /** 요청 본문의 partreq_oids -> 중복 제거한 목록. 없거나 비어 있으면 빈 Set */
    static Set<String> partreqOidsOf(Map<String, Object> request) {
        Set<String> oids = new LinkedHashSet<String>();
        Object v = request == null ? null : request.get("partreq_oids");
        if (v instanceof java.util.Collection) {
            for (Object o : (java.util.Collection<?>) v) {
                String oid = str(o);
                if (!isBlank(oid)) {
                    oids.add(oid.trim());
                }
            }
        }
        return oids;
    }

    /** ISO-8601 (+09:00) */
    private static String nowIso() {
        SimpleDateFormat f = new SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ssXXX");
        f.setTimeZone(TimeZone.getTimeZone("Asia/Seoul"));
        return f.format(new Date());
    }
}
