package com.interviewlab.bank.service;

import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.List;
import java.util.UUID;

/**
 * 导入批次互斥锁（07 §3.4「同一时刻仅允许一个处理中批次」的跨实例实现，05 B18 → 409 B4102）：
 *
 * <ul>
 *   <li>跨实例：Redis db1（02 §9 分区）SET NX PX 原子占锁——不依赖「查询未提交行」，
 *       也规避 MVCC 快照下 check-then-act 永不命中的缺陷；</li>
 *   <li>快速拒绝：第二请求 SETNX 失败即刻返回 → B4102，无阻塞等待；</li>
 *   <li>覆盖提交/回滚：锁由 {@code ImportService} 在事务模板 <b>外</b>获取、
 *       {@code finally} 中释放——{@code TransactionTemplate.execute} 返回时事务已
 *       commit/rollback 完成，杜绝「先解锁后提交」窗口；业务异常回滚同样走 finally；</li>
 *   <li>崩溃兜底：TTL 30min（文件间及提交前校验并续期）自动释放，避免死锁；
 *       Lua 比对删除保证只释放自己持有的锁（owner token，防误删他人锁）。</li>
 * </ul>
 *
 * <p>锁不可用时（Redis 不可达）异常向上传播为 500 G9901——导入入口宁可用性地拒绝，
 * 不静默放行并发导入破坏 07 §3.4 冻结语义。</p>
 */
@Component
public class ImportBatchLock {

    /** 锁键（svc-bank db1 分区内命名空间）。 */
    public static final String LOCK_KEY = "v2:bank:import:lock";

    /** TTL 兜底：单次租约时长（崩溃后自动解锁）。 */
    static final Duration LOCK_TTL = Duration.ofMinutes(30);

    /** 仅删除本人 token 的锁（compare-and-delete，防误删后继持有者的锁）。 */
    private static final DefaultRedisScript<Long> RELEASE_SCRIPT = new DefaultRedisScript<>(
            "if redis.call('get', KEYS[1]) == ARGV[1] then return redis.call('del', KEYS[1]) "
                    + "else return 0 end", Long.class);

    private static final DefaultRedisScript<Long> RENEW_SCRIPT = new DefaultRedisScript<>(
            "if redis.call('get', KEYS[1]) == ARGV[1] then return redis.call('pexpire', KEYS[1], ARGV[2]) "
                    + "else return 0 end", Long.class);

    /** 只续期本人租约，过期后禁止重新抢锁提交旧事务。 */
    public boolean renew(String token) {
        return Long.valueOf(1L).equals(redis.execute(RENEW_SCRIPT, List.of(LOCK_KEY),
                token, Long.toString(LOCK_TTL.toMillis())));
    }

    private final StringRedisTemplate redis;

    public ImportBatchLock(StringRedisTemplate redis) {
        this.redis = redis;
    }

    /** 原子尝试占锁；成功返回 owner token，失败（已有处理中批次）返回 null。 */
    public String acquire() {
        String token = UUID.randomUUID().toString();
        Boolean ok = redis.opsForValue().setIfAbsent(LOCK_KEY, token, LOCK_TTL);
        return Boolean.TRUE.equals(ok) ? token : null;
    }

    /** 释放本人持有的锁（token 不匹配时为 no-op；连接异常向上传播由调用方兜底）。 */
    public void release(String token) {
        if (token == null) {
            return;
        }
        redis.execute(RELEASE_SCRIPT, List.of(LOCK_KEY), token);
    }
}
