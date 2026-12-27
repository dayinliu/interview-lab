package com.interviewlab.bank.tracelab;

import com.interviewlab.common.web.BizException;
import com.interviewlab.common.web.ErrorCode;
import com.interviewlab.common.web.Result;
import com.interviewlab.common.web.SwTraceIds;
import org.apache.skywalking.apm.toolkit.trace.Trace;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Profile;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.TimeUnit;

/**
 * bank 内部探针（M0-2，docs/08 §3，仅 trace-lab 双门禁装配）：
 * {@code GET /internal/bank/_trace/probe?scenario=normal|error|timeout}——
 * 仅供 exam 的 {@code ProbeBankClient} 服务间直连调用（网关永不路由 /internal/**，
 * {@link com.interviewlab.common.security.InternalAccessFilter} 外部特征头拦截原样保留）。
 *
 * <p><b>normal 无条件依次执行两次真实只读操作</b>（验证 JDBC / Lettuce EXIT span）：
 * ① {@code JdbcTemplate SELECT 1}（lab_bank）② {@code StringRedisTemplate GET
 * m02:probe:sentinel}（Redis DB1，未命中也算命令成功）。禁止记录返回值、
 * 禁止本地缓存短路；连接失败直接走全局异常处理器（可辨识，绝不吞异常）。
 * 只返回固定状态与标准 {@link Result} 信封。</p>
 */
@RestController
@Profile("trace-lab")
@ConditionalOnProperty(prefix = "interviewlab.trace-lab", name = "enabled", havingValue = "true")
@EnableConfigurationProperties(BankTraceLabProperties.class)
@RequestMapping("/internal/bank/_trace")
public class InternalTraceProbeController {

    private static final Logger log = LoggerFactory.getLogger(InternalTraceProbeController.class);

    /** 固定探针键（Redis DB1，02 §9 分区）：仅存在性验证用，未命中也算成功。 */
    public static final String PROBE_REDIS_KEY = "m02:probe:sentinel";

    /** 固定延迟常量（08 §4 超时矩阵：bank 1500ms vs exam 读超时 500ms）。 */
    static final long TIMEOUT_DELAY_MS = 1500;

    private final JdbcTemplate jdbcTemplate;
    private final StringRedisTemplate stringRedisTemplate;
    private final BankTraceLabProperties properties;

    public InternalTraceProbeController(JdbcTemplate jdbcTemplate,
                                        StringRedisTemplate stringRedisTemplate,
                                        BankTraceLabProperties properties) {
        this.jdbcTemplate = jdbcTemplate;
        this.stringRedisTemplate = stringRedisTemplate;
        this.properties = properties;
    }

    @GetMapping("/probe")
    public ResponseEntity<Result<Map<String, Object>>> probe(
            @RequestParam(name = "scenario", defaultValue = "normal") String scenario) {
        // 严格白名单 + 故障开关（与 exam 侧同规则：非 normal 需 fault-enabled=true）
        BankProbeScenarios parsed = BankProbeScenarios.parse(scenario);
        if (parsed != BankProbeScenarios.NORMAL && !properties.isFaultEnabled()) {
            throw new BizException(ErrorCode.G0101);
        }
        log.info("op=GET /internal/bank/_trace/probe scenario={}", parsed.value());
        return switch (parsed) {
            case NORMAL -> ResponseEntity.ok(apply());
            case ERROR -> controlledError();
            case TIMEOUT -> timeoutScenario();
        };
    }

    /**
     * normal：两次真实只读操作（JDBC EXIT + Redis EXIT 两个独立 span）。
     * 结果值不落日志（AC7：禁采返回值）；失败异常照常抛出 → 全局处理器可辨识。
     */
    private Result<Map<String, Object>> apply() {
        jdbcProbe();
        redisProbe();
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("status", "ok");
        data.put("jdbc", "executed");
        data.put("redis", "executed");
        data.put("swTraceId", SwTraceIds.current());
        return Result.ok(data);
    }

    /** ① JDBC SELECT 1（固定常量语句，无任何绑定参数）。 */
    @Trace(operationName = "trace-lab/bank-jdbc-select1")
    void jdbcProbe() {
        jdbcTemplate.queryForObject("SELECT 1", Integer.class);
    }

    /** ② Redis GET（DB1 固定键；未命中返回 null 即成功，不记录返回值）。 */
    @Trace(operationName = "trace-lab/bank-redis-get")
    void redisProbe() {
        stringRedisTemplate.opsForValue().get(PROBE_REDIS_KEY);
    }

    /** error：固定无敏感文本的受控业务异常（B3101 → 404，经 BizException 处理器）。 */
    private ResponseEntity<Result<Map<String, Object>>> controlledError() {
        throw new BizException(ErrorCode.B3101);
    }

    /**
     * timeout：固定 {@code Thread.sleep(1500)}——响应中断（interrupt）时及时退出，
     * 返回受控降级码；未中断则睡满后返回 ok（exam 侧已超时，响应被丢弃）。
     */
    private ResponseEntity<Result<Map<String, Object>>> timeoutScenario() {
        boolean interrupted = delayForTimeoutScenario();
        if (interrupted) {
            log.warn("[TraceLab] timeout 场景睡眠被中断，及时退出");
            return ResponseEntity.status(ErrorCode.G5301.getHttpStatus())
                    .body(Result.fail(ErrorCode.G5301));
        }
        return ResponseEntity.ok(apply());
    }

    /** @Trace 局部 span：让固定 1500ms 延迟在 UI 瀑布图上可见可归因。 */
    @Trace(operationName = "trace-lab/bank-fixed-delay")
    boolean delayForTimeoutScenario() {
        try {
            TimeUnit.MILLISECONDS.sleep(TIMEOUT_DELAY_MS);
            return false;
        } catch (InterruptedException e) {
            // 恢复中断标记并立即退出（响应中断并及时退出，08 §4）
            Thread.currentThread().interrupt();
            return true;
        }
    }
}
