package com.interviewlab.api.contract.fallback;

import com.interviewlab.api.contract.client.OpsAuditInternalClient;
import com.interviewlab.api.contract.dto.AuditLogDTO;
import com.interviewlab.common.web.Result;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;


/** O7 审计上报降级：仅告警，不重试不回滚业务（02 §6 审计最终一致）。
 * 降级日志仅打印定位四元组 service/action/targetType/targetId；
 * <b>detail/ip 等业务明细一律不落日志</b>（03 §5 脱敏红线，rev-qual R1）。 */
public class OpsAuditInternalClientFallbackFactory extends AbstractInternalClientFallbackFactory<OpsAuditInternalClient> {

    private static final Logger log = LoggerFactory.getLogger(OpsAuditInternalClientFallbackFactory.class);

    @Override
    public OpsAuditInternalClient create(Throwable cause) {
        return entry -> degraded(log, describe(entry), cause);
    }

    /** 定位四元组（判空防 NPE），绝不携带 detail/ip 明细。 */
    private static String describe(AuditLogDTO entry) {
        if (entry == null) {
            return "O7 audit(<null-entry>)";
        }
        return "O7 audit(service=" + entry.service()
                + ", action=" + entry.action()
                + ", targetType=" + entry.targetType()
                + ", targetId=" + entry.targetId() + ")";
    }
}
