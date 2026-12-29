package com.interviewlab.exam.integration;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

import java.time.Duration;

/**
 * 开考互斥锁（E4102 并发开考防线的第一道闸，02 §9 Redis db3）。
 *
 * <p><b>锁键=userId 单键（rev-arch F2 修复）</b>：DB 权威复查的语义是「同一用户
 * 任一进行中场次 → 409」（05 §3.4 E4102），锁键必须与该不变式同粒度——按用户
 * 全局互斥，跨卷并发开考同样被串行化（旧实现 userId:paperId 双请求走不同锁，
 * 双双通过 DB 复查产生双 ONGOING）。</p>
 *
 * <p><b>释放时点=事务完成后</b>：调用方在拿到锁后注册
 * {@code TransactionSynchronization.afterCompletion} 释放（提交或回滚后触发）——
 * 在事务内 finally 提前释放会让后续请求在先行事务提交前通过 DB 复查
 * （READ COMMITTED 读不到未提交行），竞窗重开。</p>
 *
 * <p>E2 check-then-insert 在 DB 层的残余竞窗（READ COMMITTED 下两请求可同时通过
 * 「无进行中」检查）由本锁串行化兜底。锁 TTL 60s 为进程崩溃兜底；Redis 不可用
 * （离线切片等）→ 降级为仅 DB 检查（WARN 一次），IT 环境有 scratch Redis，
 * 并发防线在 L2 真实验证。</p>
 */
@Component
public class StartLockManager {

    private static final Logger log = LoggerFactory.getLogger(StartLockManager.class);

    /** Key 规范（02 §9）：v2:{svc}:{domain}:{key}；键=userId（按用户全局互斥）。 */
    public static final String LOCK_PREFIX = "v2:exam:attempt:start:";

    /** 锁 TTL：开考事务秒级完成，60s 为崩溃兜底。 */
    static final Duration LOCK_TTL = Duration.ofSeconds(60);

    private final ObjectProvider<StringRedisTemplate> redisProvider;
    private volatile boolean degradedWarned = false;

    public StartLockManager(ObjectProvider<StringRedisTemplate> redisProvider) {
        this.redisProvider = redisProvider;
    }

    /** 尝试获取该用户的开考互斥锁；false = 已有并发开考/进行中（E4102）。 */
    public boolean tryLock(long userId) {
        StringRedisTemplate redis = redisProvider.getIfAvailable();
        if (redis == null) {
            warnDegraded();
            return true; // Redis 缺失：跳过互斥（DB 检查仍生效）
        }
        try {
            Boolean acquired = redis.opsForValue().setIfAbsent(lockKey(userId), "1", LOCK_TTL);
            return Boolean.TRUE.equals(acquired);
        } catch (Exception e) {
            warnDegraded();
            return true;
        }
    }

    /** 释放锁（事务完成后 afterCompletion 调用；Redis 不可用静默忽略）。 */
    public void unlock(long userId) {
        StringRedisTemplate redis = redisProvider.getIfAvailable();
        if (redis == null) {
            return;
        }
        try {
            redis.delete(lockKey(userId));
        } catch (Exception e) {
            // TTL 兜底过期，不抛出
        }
    }

    private static String lockKey(long userId) {
        return LOCK_PREFIX + userId;
    }

    private void warnDegraded() {
        if (!degradedWarned) {
            degradedWarned = true;
            log.warn("[exam] Redis 不可用，开考互斥降级为仅 DB 检查（生产环境不应出现）");
        }
    }
}
