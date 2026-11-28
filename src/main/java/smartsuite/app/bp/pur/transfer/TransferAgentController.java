package smartsuite.app.bp.pur.transfer;

import java.util.List;
import java.util.Map;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestMethod;
import org.springframework.web.bind.annotation.ResponseBody;
import org.springframework.web.bind.annotation.RestController;

/**
 * 재고 이체 Agent 수동 실행/조회 엔드포인트.
 * (스케줄 실행이 필요하면 TransferAgentService.runTransferProcess() 를 @Scheduled 에서 호출)
 */
@RestController
@RequestMapping("/bp/pur/transfer")
public class TransferAgentController {

    @Autowired
    private TransferAgentService transferAgentService;

    /** 1~6 번 IF 흐름 1회 실행 */
    @RequestMapping(value = "/run", method = RequestMethod.POST)
    @ResponseBody
    public Map<String, Object> run() {
        return transferAgentService.runTransferProcess();
    }

    /** 5번 IF 후속처리(반품, 택배 0건) 대상 조회 */
    @RequestMapping(value = "/follow-up", method = RequestMethod.POST)
    @ResponseBody
    public List<Map<String, Object>> followUp(@RequestBody(required = false) Map<String, Object> param) {
        return transferAgentService.getFollowUpTargets(param);
    }
}
