package com.interviewlab.ai.service;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.interviewlab.ai.config.AiServiceProperties;
import com.interviewlab.ai.entity.AiQuotaDaily;
import com.interviewlab.ai.mapper.AiQuotaDailyMapper;
import com.interviewlab.common.redis.KeyBuilder;
import com.interviewlab.common.web.BizException;
import com.interviewlab.common.web.ErrorCode;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.List;

/**
 * AI 配额服务（05 I2 / A5101 / I13；04 ai_quota_daily 日切对账）。
 *
 * <p><b>热路径</b>：Redis db4 hash {@code v2:ai:quota:{yyyyMMdd}:{userId}}
 * （02 §9 示例 key 形制），字段 chat / interview 为当日已用计数，
 * {@code chatLimit / interviewLimit} 写入当日生效值快照；消耗走 Lua 原子
 * 「判定+自增」（避免 check-then-act 竞态），TTL 到次日 0 点（+60s 余量）。</p>
 *
 * <p><b>日切</b>：key 按日分片天然日切；Redis 不可用时降级为
 * {@code ai_quota_daily} 行级原子自增（{@code used < limit} 条件 UPDATE）兜底；
 * DB 兜底再失败则异常上抛（<b>fail-closed，HTTP 500 G9901</b>，rev-qual F4/V3
 * 口径订正——实现从无 fail-open 分支，限流兜底失败按系统错误处理）。</p>
 *
 * <p><b>消耗与退款</b>：确定性校验全部通过后才 {@link #consume}（A3101/B3101
 * 等失败路径不烧额度，rev-arch F7）；上游失败（A5201）时调用方经 {@link #release}
 * <b>退款当次额度</b>（best-effort 补偿：Redis 条件减一 + DB 快照回退，失败仅
 * WARN 不重试）；客户端中断（已产出部分内容）与上游成功后的其它异常不退
 * （已产生真实成本，口径见 ChatService/InterviewService 类注）。</p>
 *
 * <p><b>配置（I13）</b>：运行时配置存 Redis hash {@code v2:ai:quota:config}；
 * 读取次序 Redis → 当日/最近 ai_quota_daily 行（limit 快照）→ yml 默认。
 * svc-ai 独占 v2_ai 库（一服务一库），不回写 v2_ops.sys_config（04 §3.6
 * 中心配置键为 svc-admin 侧存档视图）；limit 快照保证「管理端改配置不影响
 * 已发额度」。A5101 的 Retry-After = 至次日 0 点秒数（03 §3.4）。</p>
 */
@Service
public class QuotaService {

    private static final Logger log = LoggerFactory.getLogger(QuotaService.class);

    private static final ZoneId ZONE_CN = ZoneId.of("Asia/Shanghai");
    private static final DateTimeFormatter DAY_FORMAT = DateTimeFormatter.ofPattern("yyyyMMdd");

    /** 日切 key 过期余量秒（跨 0 点窗口内旧 key 仍可读对账）。 */
    static final long DAY_KEY_TTL_GRACE_SECONDS = 60L;

    /** 配额类型（Redis hash 字段名同值）。 */
    public enum QuotaType {
        CHAT("chat"), INTERVIEW("interview");

        private final String field;

        QuotaType(String field) {
            this.field = field;
        }

        public String field() {
            return field;
        }
    }

    /** 配额运行时配置（I13 VO 同形）。 */
    public record QuotaConfig(int chatDailyLimit, int interviewDailyLimit) {
    }

    /** 单类型当日用量读数（I2 VO 组成部分）。 */
    public record QuotaUsage(long used, long limit) {
    }

    /**
     * 原子消耗脚本：KEYS[1]=用户当日 quota hash（v2:ai:quota:{yyyyMMdd}:{userId}）；
     * ARGV[1]=字段（chat/interview）；ARGV[2]=limit；ARGV[3]=chatLimit 快照；
     * ARGV[4]=interviewLimit 快照；ARGV[5]=过期毫秒时间戳。
     * 返回消耗后的计数；-1 = 已达上限（不消耗）。
     */
    static final String CONSUME_SCRIPT = """
            local cur = redis.call('HGET', KEYS[1], ARGV[1])
            if cur == false then cur = 0 end
            if tonumber(cur) >= tonumber(ARGV[2]) then return -1 end
            redis.call('HINCRBY', KEYS[1], ARGV[1], 1)
            redis.call('HSET', KEYS[1], 'chatLimit', ARGV[3])
            redis.call('HSET', KEYS[1], 'interviewLimit', ARGV[4])
            local ttl = redis.call('PTTL', KEYS[1])
            if ttl < 0 then redis.call('PEXPIREAT', KEYS[1], ARGV[5]) end
            return redis.call('HGET', KEYS[1], ARGV[1])
            """;

    private final DefaultRedisScript<String> consumeScript =
            new DefaultRedisScript<>(CONSUME_SCRIPT, String.class);

    /**
     * 退款脚本（best-effort 补偿）：字段计数 >0 才减一，返回减后的计数；0 = 无可退。
     */
    static final String RELEASE_SCRIPT = """
            local cur = redis.call('HGET', KEYS[1], ARGV[1])
            if cur == false or tonumber(cur) <= 0 then return '0' end
            return redis.call('HINCRBY', KEYS[1], ARGV[1], -1)
            """;

    private final DefaultRedisScript<String> releaseScript =
            new DefaultRedisScript<>(RELEASE_SCRIPT, String.class);

    private final StringRedisTemplate redis;
    private final AiQuotaDailyMapper quotaMapper;
    private final AiServiceProperties properties;
    private final Clock clock;

    public QuotaService(StringRedisTemplate redis, AiQuotaDailyMapper quotaMapper,
                        AiServiceProperties properties, Clock clock) {
        this.redis = redis;
        this.quotaMapper = quotaMapper;
        this.properties = properties;
        this.clock = clock;
    }

    // ---- I13 配置 ----

    /** 读运行时配置：Redis → 最近配额行 limit 快照 → yml 默认（L1 可测的降级链）。 */
    public QuotaConfig currentConfig() {
        try {
            Object chat = redis.opsForHash().get(quotaConfigKey(), "chatDailyLimit");
            Object interview = redis.opsForHash().get(quotaConfigKey(), "interviewDailyLimit");
            if (chat != null && interview != null) {
                return new QuotaConfig(Integer.parseInt(String.valueOf(chat)),
                        Integer.parseInt(String.valueOf(interview)));
            }
        } catch (Exception e) {
            log.warn("[Quota] Redis 读取配置失败，降级 DB 快照: {}", e.toString());
        }
        AiQuotaDaily latest = latestQuotaRow();
        if (latest != null) {
            return new QuotaConfig(latest.getChatLimit(), latest.getInterviewLimit());
        }
        return new QuotaConfig(properties.getQuota().getChatDailyLimit(),
                properties.getQuota().getInterviewDailyLimit());
    }

    /** 写运行时配置（Redis；失败抛出由调用方决策，I13 为管理写必须真实生效）。 */
    public void saveConfig(int chatDailyLimit, int interviewDailyLimit) {
        redis.opsForHash().put(quotaConfigKey(), "chatDailyLimit", String.valueOf(chatDailyLimit));
        redis.opsForHash().put(quotaConfigKey(), "interviewDailyLimit",
                String.valueOf(interviewDailyLimit));
    }

    // ---- I2 读数 ----

    /** 当日某类型用量（不落行，缺失按 0）。 */
    public QuotaUsage usage(long userId, QuotaType type) {
        QuotaConfig config = currentConfig();
        long limit = type == QuotaType.CHAT ? config.chatDailyLimit() : config.interviewDailyLimit();
        try {
            Object value = redis.opsForHash().get(dayKey(today(), userId), type.field());
            String text = value != null ? String.valueOf(value) : null;
            return new QuotaUsage(text != null ? Long.parseLong(text) : 0L, limit);
        } catch (Exception e) {
            log.warn("[Quota] Redis 读数失败，降级 DB 快照: {}", e.toString());
            AiQuotaDaily row = todayRow(userId);
            long used = row != null
                    ? (type == QuotaType.CHAT ? row.getChatUsed() : row.getInterviewUsed())
                    : 0L;
            return new QuotaUsage(used, limit);
        }
    }

    // ---- 消耗 ----

    /**
     * 原子消耗一次配额；超限抛 429 A5101（Retry-After=次日 0 点秒数）。
     *
     * @return 消耗后的当日计数（done 载荷 chatUsed）
     */
    public long consume(long userId, QuotaType type) {
        QuotaConfig config = currentConfig();
        int limit = type == QuotaType.CHAT ? config.chatDailyLimit() : config.interviewDailyLimit();
        try {
            String key = dayKey(today(), userId);
            String result = redis.execute(consumeScript, List.of(key),
                    type.field(),
                    String.valueOf(limit),
                    String.valueOf(config.chatDailyLimit()),
                    String.valueOf(config.interviewDailyLimit()),
                    String.valueOf(expireAtMillis()));
            if ("-1".equals(result)) {
                throw quotaExhausted();
            }
            long used = Long.parseLong(result);
            snapshotRow(userId, type, used, limit, config);
            return used;
        } catch (BizException e) {
            throw e;
        } catch (Exception e) {
            log.warn("[Quota] Redis 消耗失败，降级 DB 行级自增: {}", e.toString());
            return consumeViaDb(userId, type, config);
        }
    }

    /** DB 兜底：条件自增（used < limit），影响行数 0 = 已达上限。 */
    private long consumeViaDb(long userId, QuotaType type, QuotaConfig config) {        LocalDate date = today();
        ensureTodayRow(userId, config);
        String usedColumn = type == QuotaType.CHAT ? "chat_used" : "interview_used";
        String limitColumn = type == QuotaType.CHAT ? "chat_limit" : "interview_limit";
        int updated = quotaMapper.update(null, new com.baomidou.mybatisplus.core.conditions.update.UpdateWrapper<AiQuotaDaily>()
                .eq("user_id", userId)
                .eq("quota_date", date)
                .apply(usedColumn + " < " + limitColumn)
                .setSql(usedColumn + " = " + usedColumn + " + 1"));
        if (updated == 0) {
            throw quotaExhausted();
        }
        AiQuotaDaily row = todayRow(userId);
        return type == QuotaType.CHAT ? row.getChatUsed() : row.getInterviewUsed();
    }

    // ---- 退款（上游失败补偿，best-effort 不重试） ----

    /**
     * 退还当次消耗（上游失败 A5201 时调用方补偿）：Redis 条件减一（>0 才减），
     * 失败/不可用 → DB 快照条件回退（used > 0）兜底；再失败仅 WARN（补偿性动作
     * 不重试不抛出，最终一致口径与 consume 的快照写一致）。
     */
    public void release(long userId, QuotaType type) {
        try {
            String result = redis.execute(releaseScript, List.of(dayKey(today(), userId)), type.field());
            if (!"0".equals(result)) {
                snapshotRowRelease(userId, type);
                return;
            }
        } catch (Exception e) {
            log.warn("[Quota] Redis 退款失败，降级 DB 条件回退: {}", e.toString());
        }
        releaseViaDb(userId, type);
    }

    private void snapshotRowRelease(long userId, QuotaType type) {
        try {
            AiQuotaDaily row = todayRow(userId);
            if (row == null) {
                return;
            }
            if (type == QuotaType.CHAT && row.getChatUsed() != null && row.getChatUsed() > 0) {
                row.setChatUsed(row.getChatUsed() - 1);
            } else if (type == QuotaType.INTERVIEW && row.getInterviewUsed() != null
                    && row.getInterviewUsed() > 0) {
                row.setInterviewUsed(row.getInterviewUsed() - 1);
            }
            quotaMapper.updateById(row);
        } catch (Exception e) {
            log.warn("[Quota] 退款 DB 快照回退失败 userId={} type={}: {}", userId, type, e.toString());
        }
    }

    private void releaseViaDb(long userId, QuotaType type) {
        try {
            String usedColumn = type == QuotaType.CHAT ? "chat_used" : "interview_used";
            quotaMapper.update(null, new com.baomidou.mybatisplus.core.conditions.update.UpdateWrapper<AiQuotaDaily>()
                    .eq("user_id", userId)
                    .eq("quota_date", today())
                    .apply(usedColumn + " > 0")
                    .setSql(usedColumn + " = " + usedColumn + " - 1"));
        } catch (Exception e) {
            log.warn("[Quota] 退款 DB 兜底失败 userId={} type={}: {}", userId, type, e.toString());
        }
    }

    private void ensureTodayRow(long userId, QuotaConfig config) {
        if (todayRow(userId) == null) {
            AiQuotaDaily row = new AiQuotaDaily();
            row.setUserId(userId);
            row.setQuotaDate(today());
            row.setChatUsed(0);
            row.setChatLimit(config.chatDailyLimit());
            row.setInterviewUsed(0);
            row.setInterviewLimit(config.interviewDailyLimit());
            try {
                quotaMapper.insert(row);
            } catch (org.springframework.dao.DuplicateKeyException ignored) {
                // 并发首建竞态：已有行即可
            }
        }
    }

    /** 消耗后快照当日行（used + 当日生效 limit；失败仅 WARN，Redis 为权威热路径）。 */
    private void snapshotRow(long userId, QuotaType type, long used, int limit,
                             QuotaConfig config) {
        try {
            ensureTodayRow(userId, config);
            AiQuotaDaily row = todayRow(userId);
            if (row == null) {
                return;
            }
            if (type == QuotaType.CHAT) {
                row.setChatUsed((int) used);
            } else {
                row.setInterviewUsed((int) used);
            }
            row.setChatLimit(config.chatDailyLimit());
            row.setInterviewLimit(config.interviewDailyLimit());
            quotaMapper.updateById(row);
        } catch (Exception e) {
            log.warn("[Quota] 日切快照写库失败 userId={} type={}: {}", userId, type, e.toString());
        }
    }

    // ---- Retry-After ----

    /** A5101：至次日 0 点（东八区）秒数（含 1s 余量，防边界瞬间重试仍撞 0 点窗口）。 */
    public long retryAfterSecondsToMidnight() {
        LocalDateTime now = LocalDateTime.now(clock.withZone(ZONE_CN));
        LocalDateTime nextMidnight = now.toLocalDate().plusDays(1).atStartOfDay();
        return Math.max(1L, Duration.between(now, nextMidnight).getSeconds() + 1L);
    }

    private BizException quotaExhausted() {
        return new BizException(ErrorCode.A5101,
                ErrorCode.A5101.getDefaultMessage(), retryAfterSecondsToMidnight());
    }

    // ---- 内部 ----

    private LocalDate today() {
        return LocalDate.now(clock.withZone(ZONE_CN));
    }

    /** 02 §9 冻结形制：v2:ai:quota:{yyyyMMdd}:{userId}（hash：chat/interview/chatLimit/interviewLimit）。 */
    private String dayKey(LocalDate date, long userId) {
        return KeyBuilder.build(KeyBuilder.SVC_AI, KeyBuilder.DOMAIN_QUOTA,
                date.format(DAY_FORMAT) + ":" + userId);
    }

    private String quotaConfigKey() {
        return KeyBuilder.build(KeyBuilder.SVC_AI, KeyBuilder.DOMAIN_QUOTA, "config");
    }

    private long expireAtMillis() {
        LocalDateTime nextMidnight = today().plusDays(1).atStartOfDay();
        return nextMidnight.atZone(ZONE_CN).toInstant().toEpochMilli()
                + DAY_KEY_TTL_GRACE_SECONDS * 1000L;
    }

    private AiQuotaDaily todayRow(long userId) {
        return quotaMapper.selectOne(new QueryWrapper<AiQuotaDaily>()
                .eq("user_id", userId)
                .eq("quota_date", today()));
    }

    private AiQuotaDaily latestQuotaRow() {
        List<AiQuotaDaily> rows = quotaMapper.selectList(new QueryWrapper<AiQuotaDaily>()
                .orderByDesc("quota_date")
                .last("LIMIT 1"));
        return rows.isEmpty() ? null : rows.get(0);
    }
}
