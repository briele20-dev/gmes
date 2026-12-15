package pur.transfer;

import java.util.List;
import java.util.Map;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestMethod;
import org.springframework.web.bind.annotation.ResponseBody;
import org.springframework.web.bind.annotation.RestController;

/**
 * 재고 이체 Agent 수동 실행/조회 엔드포인트.
 * 후속처리는 TransferScheduler 가 1분 주기로 실행한다.
 */
@RestController
@RequestMapping("/bp/pur/transfer")
public class TransferController {

    @Autowired
    private TransferService transferService;

    @Autowired
    private TransferFollowUpService followUpService;

    /** 신규이체 : 1번 IF 조회 ~ 2/3/7번 IF 처리 1회 실행 */
    @RequestMapping(value = "/run", method = RequestMethod.POST)
    @ResponseBody
    public Map<String, Object> run() {
        return transferService.runTransferProcess(TransferConst.EXEC_TYPE_MANUAL);
    }

    /** 후속처리(반품, 택배 0건) : 5번 IF 조회 ~ 7번 IF 역이체, 4번 IF To Bin 원복 1회 실행 */
    @RequestMapping(value = "/follow-up/run", method = RequestMethod.POST)
    @ResponseBody
    public Map<String, Object> runFollowUp() {
        return followUpService.runFollowUpProcess(TransferConst.EXEC_TYPE_MANUAL);
    }

    /** 5번 IF 후속처리 대상 조회만 (처리하지 않음). [TEMP] followup-source=DB 면 STOCK_FU_FCT_EMS 조회 */
    @RequestMapping(value = "/follow-up", method = {RequestMethod.GET, RequestMethod.POST})
    @ResponseBody
    public List<Map<String, Object>> followUpTargets() {
        return followUpService.getFollowUpTargets();
    }
}
