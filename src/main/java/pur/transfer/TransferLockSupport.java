package pur.transfer;

import java.net.InetAddress;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import static pur.transfer.TransferConst.*;

/**
 * 프로세스 실행 락 (STOCK_AGENT_LOCK).
 *
 * 배치(스케줄러)와 챗봇 즉시 실행, WAS 2대(로드밸런싱 / Active-Standby) 어느 경우에도
 * 같은 프로세스가 동시에 실행되지 않도록 DB 에서 선점한다. 같은 JVM 안의 중복 호출도 같은 방식으로 막힌다.
 *
 * - 락 이름별로 1행. 신규이체(LOCK_TRANSFER) / 후속처리(LOCK_FOLLOWUP) 는 서로 독립이다.
 * - 선점하지 못하면 기다리지 않고 바로 돌려보낸다 (호출 측이 ALREADY_RUNNING 으로 응답).
 * - 서버가 비정상 종료되어 락이 남아도 만료 시각(EXPIRE_DT)이 지나면 다음 실행이 선점한다.
 *   실행 중에는 건마다 renew() 로 만료 시각을 연장하므로, 만료 시간은 "건 하나 처리 시간"보다 길면 된다.
 */
@Component
public class TransferLockSupport {

    private static final Logger LOG = LoggerFactory.getLogger(TransferLockSupport.class);

    @Autowired
    private TransferRepository repository;

    /** 락 만료 시간(분). 건마다 연장되므로 건 하나 처리 + IF-1 조회 시간보다 길게 둔다 */
    @Value("${transfer.lock.expire-minutes:10}")
    private int expireMinutes;

    private final String ownerNm = resolveOwner();

    /**
     * 락 선점.
     * @return 선점 성공 시 실행 토큰(release/renew 에 사용), 이미 다른 실행이 잡고 있으면 null
     */
    public String tryAcquire(String lockNm, String execType) {
        String token = ownerNm + ":" + UUID.randomUUID();
        Map<String, Object> param = new HashMap<String, Object>();
        param.put("LOCK_NM", lockNm);
        param.put("RUN_TOKEN", token);
        param.put(EXEC_TYPE_CD, execType);
        param.put("OWNER_NM", ownerNm);
        param.put("EXPIRE_MIN", expireMinutes);

        int updated = repository.acquireLock(param);
        if (updated == 0 && repository.selectLock(lockNm) == null) {
            // 락 행이 아직 없는 환경 : 만들고 다시 시도 (동시에 만들면 한쪽은 유니크 오류 -> 무시)
            try {
                repository.insertLockIfMissing(lockNm);
            } catch (Exception e) {
                LOG.debug("[LOCK] 락 행 생성 경합 {} : {}", lockNm, e.getMessage());
            }
            updated = repository.acquireLock(param);
        }
        if (updated > 0) {
            LOG.info("[LOCK] 선점 {} execType={} owner={}", lockNm, execType, ownerNm);
            return token;
        }
        LOG.info("[LOCK] 이미 실행 중 {} -> 건너뜀 (요청 execType={})", lockNm, execType);
        return null;
    }

    /** 만료 시각 연장. false 면 락을 잃은 것 (만료 후 다른 실행이 선점) */
    public boolean renew(String lockNm, String token) {
        Map<String, Object> param = new HashMap<String, Object>();
        param.put("LOCK_NM", lockNm);
        param.put("RUN_TOKEN", token);
        param.put("EXPIRE_MIN", expireMinutes);
        return repository.renewLock(param) > 0;
    }

    /** 락 해제. 예외가 나도 호출 측 흐름을 막지 않는다 (남아도 만료 시각에 풀림) */
    public void release(String lockNm, String token) {
        try {
            Map<String, Object> param = new HashMap<String, Object>();
            param.put("LOCK_NM", lockNm);
            param.put("RUN_TOKEN", token);
            repository.releaseLock(param);
        } catch (Exception e) {
            LOG.error("[LOCK] 해제 실패 {} (만료 시각 {}분 후 자동 해제)", lockNm, expireMinutes, e);
        }
    }

    /** 이미 실행 중일 때의 응답 (챗봇 안내용). 실행 유형, 시작 시각, 서버 이름 포함 */
    public Map<String, Object> alreadyRunning(String lockNm) {
        Map<String, Object> res = new LinkedHashMap<String, Object>();
        res.put("RESULT", RESULT_ALREADY_RUNNING);
        res.put("MESSAGE", "현재 재고 이체 처리가 진행 중입니다. 잠시 후 다시 요청해 주세요.");
        try {
            Map<String, Object> lock = repository.selectLock(lockNm);
            if (lock != null) {
                res.put("RUNNING_EXEC_TYPE", lock.get(EXEC_TYPE_CD));
                res.put("RUNNING_SINCE", lock.get("START_DT"));
                res.put("RUNNING_OWNER", lock.get("OWNER_NM"));
            }
        } catch (Exception e) {
            LOG.warn("[LOCK] 락 상태 조회 실패 {}", lockNm, e);
        }
        return res;
    }

    private static String resolveOwner() {
        try {
            return InetAddress.getLocalHost().getHostName();
        } catch (Exception e) {
            return "unknown-host";
        }
    }
}
