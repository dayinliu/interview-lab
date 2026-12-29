package com.interviewlab.ai.service;

import com.interviewlab.common.redis.KeyBuilder;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

import java.time.Duration;

/**
 * 面试轮次并发防护（rev-sec C5 修复）：同一会话同一轮的并发 reply 在
 * 「assistant 计数 check-then-act」竞窗下可双双通过校验，超出计划轮数。
 *
 * <p>实现：reply 进入时以 {@code SETNX v2:ai:interview:reply:{sessionId}:{round}}
 * 认领「第 round 轮应答权」，TTL 覆盖整场流式（流超时 60s + 余量）；后到者
 * A3101 拒绝。正常完成即释放（失败靠 TTL 自愈），Redis 不可用 → 跳过认领
 * 降级（与 StartLockManager 同款降级语义，单实例自伤型竞态可容忍）。</p>
 */
@Component
public class InterviewReplyGuard {

    private static final Logger log = LoggerFactory.getLogger(InterviewReplyGuard.class);

    /** Key 规范（02 §9）：v2:{svc}:{domain}:{key}。 */
    public static final String CLAIM_PREFIX = "reply:";

    /** 单轮认领 TTL：覆盖流式全程（上游整体超时 60s）+ 余量，崩溃自愈。 */
    static final Duration CLAIM_TTL = Duration.ofSeconds(120);

    private final ObjectProvider<StringRedisTemplate> redisProvider;
    private volatile boolean degradedWarned = false;

    public InterviewReplyGuard(ObjectProvider<StringRedisTemplate> redisProvider) {
        this.redisProvider = redisProvider;
    }

    /**
     * 认领第 {@code round} 轮应答权；false = 该轮已有在途应答（A3101）。
     * Redis 不可用时放行（降级，仅告警一次）。
     */
    public boolean tryClaim(long sessionId, int round) {
        StringRedisTemplate redis = redisProvider.getIfAvailable();
        if (redis == null) {
            warnDegraded();
            return true;
        }
        try {
            Boolean claimed = redis.opsForValue().setIfAbsent(claimKey(sessionId, round), "1", CLAIM_TTL);
            return Boolean.TRUE.equals(claimed);
        } catch (Exception e) {
            warnDegraded();
            return true;
        }
    }

    /** 释放认领（应答流结束后调用；Redis 不可用静默忽略，TTL 兜底）。 */
    public void release(long sessionId, int round) {
        StringRedisTemplate redis = redisProvider.getIfAvailable();
        if (redis == null) {
            return;
        }
        try {
            redis.delete(claimKey(sessionId, round));
        } catch (Exception e) {
            // TTL 兜底过期，不抛出
        }
    }

    private static String claimKey(long sessionId, int round) {
        return KeyBuilder.build(KeyBuilder.SVC_AI, "interview", CLAIM_PREFIX + sessionId + ":" + round);
    }

    private void warnDegraded() {
        if (!degradedWarned) {
            degradedWarned = true;
            log.warn("[ai] Redis 不可用，面试轮次并发认领降级放行（单实例可容忍）");
        }
    }
}
