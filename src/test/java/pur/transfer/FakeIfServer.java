package pur.transfer;

import java.io.IOException;
import java.io.InputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Executors;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

/**
 * EMS / ERP 를 대신하는 로컬 HTTP 서버.
 * 경로별로 응답을 순서대로 예약할 수 있고(reply, replyEms), 예약이 없으면 성공으로 응답한다.
 * 성공 응답 : 2번(승인), 3번(반려), 4번(원복)은 IF_SUCYN = Y 형식, 나머지는 RESULT_CD = S.
 * 받은 요청 본문은 경로별로 기록한다(requests).
 */
class FakeIfServer {

    static final String REQUEST_LIST = "/if/transfer/request-list";
    static final String APPROVE      = "/if/transfer/approve";
    static final String REJECT       = "/if/transfer/reject";
    static final String RESTORE      = "/if/transfer/restore-bin";
    static final String FOLLOW_UP    = "/if/transfer/follow-up";
    static final String ERP          = "/if/erp/transfer";

    /** 클라이언트 읽기 제한시간(AbstractTransferTest.READ_TIMEOUT_MS)보다 길게 응답을 늦춘다 */
    private static final long SLOW_MS = 1500;

    private static final class Reply {
        private final int status;
        private final Object body;
        private final long delayMs;

        private Reply(int status, Object body, long delayMs) {
            this.status = status;
            this.body = body;
            this.delayMs = delayMs;
        }
    }

    private final ObjectMapper json = new ObjectMapper();
    private final HttpServer server;
    private final Map<String, Deque<Reply>> replies = new HashMap<String, Deque<Reply>>();
    private final Map<String, Object> lists = new HashMap<String, Object>();
    private final Map<String, List<Map<String, Object>>> requests = new HashMap<String, List<Map<String, Object>>>();

    FakeIfServer() {
        try {
            server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
        server.createContext("/", this::handle);
        server.setExecutor(Executors.newCachedThreadPool(r -> {
            Thread t = new Thread(r, "fake-if");
            t.setDaemon(true);
            return t;
        }));
        server.start();
    }

    String baseUrl() {
        return "http://localhost:" + server.getAddress().getPort();
    }

    synchronized void reset() {
        replies.clear();
        lists.clear();
        requests.clear();
    }

    /** 1번 / 5번 IF 조회 결과. 다시 지정할 때까지 계속 같은 목록을 준다 */
    synchronized void list(String path, List<Map<String, Object>> rows) {
        lists.put(path, rows);
    }

    /** 다음 호출 1건의 응답 (RESULT_CD, RESULT_MSG) */
    void reply(String path, String resultCd, String resultMsg) {
        Map<String, Object> body = new HashMap<String, Object>();
        body.put("RESULT_CD", resultCd);
        body.put("RESULT_MSG", resultMsg);
        enqueue(path, new Reply(200, body, 0));
    }

    /** 2번(승인), 3번(반려), 4번(원복) IF 의 다음 호출 1건의 응답 */
    void replyEms(String path, String sucyn, String code, String message) {
        enqueue(path, new Reply(200, emsBody(sucyn, code, message), 0));
    }

    /** 2번, 3번, 4번 IF 응답 본문 */
    static Map<String, Object> emsBody(String sucyn, String code, String message) {
        Map<String, Object> body = new HashMap<String, Object>();
        body.put("IF_SUCYN", sucyn);
        body.put("IF_MSG", message);
        body.put("code", code);
        body.put("message", message);
        body.put("result", "Y".equals(sucyn) ? new HashMap<String, Object>() : null);
        return body;
    }

    /** 다음 호출 1건을 지정한 본문(JSON)으로 응답 */
    void replyBody(String path, int status, Object body) {
        enqueue(path, new Reply(status, body, 0));
    }

    /** 다음 호출 1건을 HTTP 오류로 응답 */
    void replyHttp(String path, int status, String text) {
        enqueue(path, new Reply(status, text, 0));
    }

    /** 다음 호출 1건은 요청만 받고 응답을 늦춰 타임아웃을 낸다 */
    void replyTimeout(String path) {
        enqueue(path, new Reply(200, new HashMap<String, Object>(), SLOW_MS));
    }

    private synchronized void enqueue(String path, Reply reply) {
        replies.computeIfAbsent(path, k -> new ArrayDeque<Reply>()).add(reply);
    }

    /** 경로로 들어온 요청 본문 목록 (호출 순서) */
    synchronized List<Map<String, Object>> requests(String path) {
        return new ArrayList<Map<String, Object>>(requests.getOrDefault(path, new ArrayList<Map<String, Object>>()));
    }

    @SuppressWarnings("unchecked")
    private void handle(HttpExchange ex) throws IOException {
        String path = ex.getRequestURI().getPath();
        byte[] in;
        try (InputStream is = ex.getRequestBody()) {
            in = is.readAllBytes();
        }
        Map<String, Object> req = in.length == 0 ? new HashMap<String, Object>() : json.readValue(in, Map.class);

        Reply reply;
        synchronized (this) {
            requests.computeIfAbsent(path, k -> new ArrayList<Map<String, Object>>()).add(req);
            Deque<Reply> queue = replies.get(path);
            reply = queue == null ? null : queue.poll();
            if (reply == null) {
                Object body = lists.get(path);
                if (body == null) {
                    body = REQUEST_LIST.equals(path) || FOLLOW_UP.equals(path)
                            ? new ArrayList<Object>()
                            : APPROVE.equals(path) || REJECT.equals(path) || RESTORE.equals(path)
                                    ? emsBody("Y", "200", "SUCCESS") : Map.of("RESULT_CD", "S");
                }
                reply = new Reply(200, body, 0);
            }
        }
        if (reply.delayMs > 0) {
            try {
                Thread.sleep(reply.delayMs);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
        byte[] out = reply.body instanceof String
                ? ((String) reply.body).getBytes(StandardCharsets.UTF_8) : json.writeValueAsBytes(reply.body);
        ex.getResponseHeaders().add("Content-Type",
                reply.body instanceof String ? "text/plain;charset=UTF-8" : "application/json");
        ex.sendResponseHeaders(reply.status, out.length == 0 ? -1 : out.length);
        ex.getResponseBody().write(out);
        ex.close();
    }
}
