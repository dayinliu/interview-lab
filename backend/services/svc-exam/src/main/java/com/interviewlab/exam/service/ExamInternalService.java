package com.interviewlab.exam.service;

import com.interviewlab.api.contract.dto.ExamStatsSummaryDTO;
import com.interviewlab.api.contract.dto.ExamTrendDTO;
import com.interviewlab.common.web.BizException;
import com.interviewlab.common.web.ErrorCode;
import com.interviewlab.exam.entity.ExamAttempt;
import org.springframework.stereotype.Service;

import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * svc-exam internal 服务（05 §5.4.5 E13/E14，仅 compose 内网可达：
 * gateway 不路由 /internal + InternalAccessFilter 双保险，02 §3.2/§6）。
 * 口径：todayAttempts=今日开考场次；examAttempts 按开考日（start_at）归日。
 */
@Service
public class ExamInternalService {

    /** E14 趋势天数上限（05 契约 days≤90）。 */
    public static final int MAX_TREND_DAYS = 90;

    private static final DateTimeFormatter DATE_FORMAT = DateTimeFormatter.ofPattern("yyyy-MM-dd");

    private final AttemptService attemptService;

    public ExamInternalService(AttemptService attemptService) {
        this.attemptService = attemptService;
    }

    /** E13 考试统计汇总（svc-admin O1 数据源）。 */
    public ExamStatsSummaryDTO statsSummary() {
        long attemptTotal = attemptService.countAll();
        long todayAttempts = attemptService.listStartedToday().size();
        long ongoingCount = attemptService.countOngoing();
        return new ExamStatsSummaryDTO(attemptTotal, todayAttempts, ongoingCount);
    }

    /** E14 考试趋势（连续日期 0 填充；days 越界 G0101）。 */
    public List<ExamTrendDTO> statsTrend(Integer days) {
        if (days == null || days < 1 || days > MAX_TREND_DAYS) {
            throw new BizException(ErrorCode.G0101);
        }
        LocalDate today = LocalDate.now();
        LocalDate start = today.minusDays(days - 1L);
        Map<String, Long> counts = new LinkedHashMap<>();
        for (int i = 0; i < days; i++) {
            counts.put(DATE_FORMAT.format(start.plusDays(i)), 0L);
        }
        for (ExamAttempt attempt : attemptService.listSince(start.atStartOfDay())) {
            if (attempt.getStartAt() != null) {
                counts.merge(DATE_FORMAT.format(attempt.getStartAt()), 1L, Long::sum);
            }
        }
        List<ExamTrendDTO> trend = new ArrayList<>(days);
        for (Map.Entry<String, Long> entry : new java.util.TreeMap<>(counts).entrySet()) {
            trend.add(new ExamTrendDTO(entry.getKey(), entry.getValue()));
        }
        return trend;
    }
}
