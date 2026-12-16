package pur.transfer;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * 재고이체 Agent 스케줄.
 *
 * IF-01 이체요청(신규이체) : 기본 30분 주기, 기본값 비활성화.
 * IF-05 후속처리(반품, 택배 0건) : 기본 1분 주기, 기본값 비활성화.
 * 두 스케줄 모두 transfer.*.schedule.enabled=true 로 바꿔야 실행된다.
 * fixedDelay 라서 이전 실행이 끝난 뒤 1분 후에 다음 실행이 시작된다 (같은 서버 안에서는 겹치지 않음).
 * 여러 서버에서 동시에 돌리면 같은 건을 중복 처리할 수 있으므로 한 서버에서만 켠다.
 *
 * 프로젝트에 이미 @EnableScheduling 이 있으면 여기 것은 지워도 된다.
 */
@Component
@EnableScheduling
public class TransferScheduler {

    private static final Logger LOG = LoggerFactory.getLogger(TransferScheduler.class);

    @Autowired
    private TransferService transferService;

    @Autowired
    private TransferFollowUpService followUpService;

    @Value("${transfer.request.schedule.enabled:false}")
    private boolean requestEnabled;

    @Value("${transfer.followup.schedule.enabled:false}")
    private boolean followUpEnabled;

    @Scheduled(fixedDelayString = "${transfer.request.schedule.fixed-delay-ms:1800000}",
               initialDelayString = "${transfer.request.schedule.initial-delay-ms:5000}")
    public void runTransferRequest() {
        if (!requestEnabled) {
            return;
        }
        try {
            transferService.runTransferProcess(TransferConst.EXEC_TYPE_BATCH);
        } catch (Exception e) {
            // 1번 IF 조회 실패 등 : 다음 주기에 다시 실행
            LOG.error("[TRANSFER] 스케줄 실행 실패", e);
        }
    }

    @Scheduled(fixedDelayString = "${transfer.followup.schedule.fixed-delay-ms:60000}",
               initialDelayString = "${transfer.followup.schedule.initial-delay-ms:5000}")
    public void runFollowUp() {
        if (!followUpEnabled) {
            return;
        }
        try {
            followUpService.runFollowUpProcess(TransferConst.EXEC_TYPE_BATCH);
        } catch (Exception e) {
            // 5번 IF 조회 실패 등 : 다음 주기에 다시 실행
            LOG.error("[FOLLOW-UP] 스케줄 실행 실패", e);
        }
    }
}
