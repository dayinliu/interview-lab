package com.interviewlab.ai.service;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.interviewlab.ai.entity.ChatMessage;
import com.interviewlab.ai.entity.ChatSession;
import com.interviewlab.ai.mapper.ChatMessageMapper;
import com.interviewlab.ai.mapper.ChatSessionMapper;
import com.interviewlab.api.contract.dto.AiStatsSummaryDTO;
import com.interviewlab.api.contract.dto.AiTrendDTO;
import com.interviewlab.common.web.BizException;
import com.interviewlab.common.web.ErrorCode;
import org.springframework.stereotype.Service;

import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * AI 统计（05 I14/I15，svc-admin O1/O2 数据源）。
 *
 * <ul>
 *   <li>todayCalls = 当日 assistant 消息数（每次成功上游调用恰好产出一条）；</li>
 *   <li>todayTokens = 当日消息 prompt_tokens + completion_tokens 之和；</li>
 *   <li>activeSessions = 进行中（status=1）会话数；</li>
 *   <li>trend = 按日 assistant 消息数（日期缺失补 0，days≤90）。</li>
 * </ul>
 */
@Service
public class AiStatsService {

    private static final ZoneId ZONE_CN = ZoneId.of("Asia/Shanghai");
    private static final DateTimeFormatter DATE_FORMAT = DateTimeFormatter.ofPattern("yyyy-MM-dd");

    static final int TREND_DAYS_MAX = 90;

    private final ChatMessageMapper messageMapper;
    private final ChatSessionMapper sessionMapper;

    public AiStatsService(ChatMessageMapper messageMapper, ChatSessionMapper sessionMapper) {
        this.messageMapper = messageMapper;
        this.sessionMapper = sessionMapper;
    }

    /** I14 {todayCalls, todayTokens, activeSessions}。 */
    public AiStatsSummaryDTO statsSummary() {
        LocalDate today = LocalDate.now(ZONE_CN);
        List<Map<String, Object>> callRows = messageMapper.selectMaps(new QueryWrapper<ChatMessage>()
                .select("COUNT(*) AS calls",
                        "COALESCE(SUM(COALESCE(prompt_tokens,0) + COALESCE(completion_tokens,0)),0) AS tokens")
                .eq("role", ChatMessage.ROLE_ASSISTANT)
                .ge("created_at", today.atStartOfDay()));
        long todayCalls = 0;
        long todayTokens = 0;
        if (!callRows.isEmpty()) {
            Object calls = callRows.get(0).get("calls");
            Object tokens = callRows.get(0).get("tokens");
            todayCalls = calls != null ? ((Number) calls).longValue() : 0L;
            todayTokens = tokens != null ? ((Number) tokens).longValue() : 0L;
        }
        Long active = sessionMapper.selectCount(new QueryWrapper<ChatSession>()
                .eq("status", ChatSession.STATUS_ACTIVE));
        return new AiStatsSummaryDTO(todayCalls, todayTokens, active == null ? 0L : active);
    }

    /** I15 趋势（days≤90，否则 G0101；日期升序，缺失日补 0）。 */
    public List<AiTrendDTO> statsTrend(Integer days) {
        if (days == null || days < 1 || days > TREND_DAYS_MAX) {
            throw new BizException(ErrorCode.G0101, "days 仅支持 1~" + TREND_DAYS_MAX);
        }
        LocalDate today = LocalDate.now(ZONE_CN);
        LocalDate start = today.minusDays(days - 1L);
        List<Map<String, Object>> rows = messageMapper.selectMaps(new QueryWrapper<ChatMessage>()
                .select("DATE_FORMAT(created_at, '%Y-%m-%d') AS d", "COUNT(*) AS calls")
                .eq("role", ChatMessage.ROLE_ASSISTANT)
                .ge("created_at", start.atStartOfDay())
                .groupBy("d"));
        Map<String, Long> callsByDate = new HashMap<>();
        for (Map<String, Object> row : rows) {
            Object date = row.get("d");
            Object calls = row.get("calls");
            if (date != null) {
                callsByDate.put(String.valueOf(date),
                        calls != null ? ((Number) calls).longValue() : 0L);
            }
        }
        List<AiTrendDTO> trend = new ArrayList<>();
        for (LocalDate date = start; !date.isAfter(today); date = date.plusDays(1)) {
            String key = date.format(DATE_FORMAT);
            trend.add(new AiTrendDTO(key, callsByDate.getOrDefault(key, 0L)));
        }
        return trend;
    }
}
