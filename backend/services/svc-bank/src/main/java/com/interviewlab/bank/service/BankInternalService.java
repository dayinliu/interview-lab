package com.interviewlab.bank.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.interviewlab.api.contract.dto.BankStatsSummaryDTO;
import com.interviewlab.api.contract.dto.BankTrendDTO;
import com.interviewlab.api.contract.dto.QuestionSnapDTO;
import com.interviewlab.bank.entity.Category;
import com.interviewlab.bank.entity.ImportBatch;
import com.interviewlab.bank.entity.Position;
import com.interviewlab.bank.entity.Question;
import com.interviewlab.bank.mapper.CategoryMapper;
import com.interviewlab.bank.mapper.ImportBatchMapper;
import com.interviewlab.bank.mapper.PositionMapper;
import com.interviewlab.bank.mapper.QuestionMapper;
import com.interviewlab.common.web.BizException;
import com.interviewlab.common.web.ErrorCode;
import org.springframework.stereotype.Service;

import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * svc-bank internal 服务（05 §5.4.2 B31~B34，服务间档）。
 * learning/exam/ai 只读拉取题目快照与统计（02 §8 无环图：bank 是被依赖底层，永不回调他人）。
 * 仅 compose 内网可达：gateway 不路由 /internal + InternalAccessFilter 双保险（02 §3.2/§6）。
 */
@Service
public class BankInternalService {

    /** B31 批量查询上限（防内部误用全表拉取，与 svc-user A16 同口径）。 */
    public static final int MAX_BATCH_IDS = 500;

    /** B32 单次抽样上限。 */
    public static final int MAX_SAMPLE_COUNT = 50;

    /** B34 趋势天数上限（05 契约 days≤90）。 */
    public static final int MAX_TREND_DAYS = 90;

    private static final DateTimeFormatter DATE_FORMAT = DateTimeFormatter.ofPattern("yyyy-MM-dd");

    private final QuestionMapper questionMapper;
    private final CategoryMapper categoryMapper;
    private final PositionMapper positionMapper;
    private final ImportBatchMapper importBatchMapper;
    private final QcIssueStatsPort qcIssueStatsPort;
    private final TaxonomyService taxonomyService;

    /** qc_issue 统计端口（避免 internal 服务依赖完整 QcIssueService；测试可桩）。 */
    public interface QcIssueStatsPort {
        long countPending();

        long countBlockingPending();
    }

    public BankInternalService(QuestionMapper questionMapper, CategoryMapper categoryMapper,
                               PositionMapper positionMapper, ImportBatchMapper importBatchMapper,
                               QcIssueStatsPort qcIssueStatsPort, TaxonomyService taxonomyService) {
        this.questionMapper = questionMapper;
        this.categoryMapper = categoryMapper;
        this.positionMapper = positionMapper;
        this.importBatchMapper = importBatchMapper;
        this.qcIssueStatsPort = qcIssueStatsPort;
        this.taxonomyService = taxonomyService;
    }

    /** B31 题目快照批量（任意状态——快照消费方自行校验上架，04 §4 快照策略）。 */
    public List<QuestionSnapDTO> questionsBatch(String ids) {
        List<Long> idList = parseIds(ids);
        if (idList.isEmpty()) {
            return List.of();
        }
        Map<Long, Question> questions = questionMapper.selectBatchIds(idList).stream()
                .collect(Collectors.toMap(Question::getId, Function.identity()));
        if (questions.isEmpty()) {
            return List.of();   // 全部缺失直接返回，避免空集合 IN()
        }
        Map<Long, Category> categories = categoryMapper.selectBatchIds(
                        questions.values().stream().map(Question::getCategoryId).distinct().toList()).stream()
                .collect(Collectors.toMap(Category::getId, Function.identity()));
        Map<Long, Position> positions = positionMapper.selectBatchIds(
                        questions.values().stream().map(Question::getPositionId).distinct().toList()).stream()
                .collect(Collectors.toMap(Position::getId, Function.identity()));
        List<QuestionSnapDTO> out = new ArrayList<>(idList.size());
        for (Long id : idList) {
            Question q = questions.get(id);
            if (q == null) {
                continue;   // 缺失 id 跳过——消费方按「题目已不存在」处理（04 §4）
            }
            Category category = categories.get(q.getCategoryId());
            Position position = positions.get(q.getPositionId());
            out.add(new QuestionSnapDTO(q.getId(), q.getTitle(), q.getDifficulty(),
                    position != null ? position.getCode() : null,
                    q.getCategoryId(), category != null ? category.getName() : null,
                    q.getStatus()));
        }
        return out;
    }

    /** B32 抽样出参（{@code shortResult} → 响应顶层 {@code short}：命中数 < 请求数，含空结果）。 */
    public record SampleResult(List<QuestionSnapDTO> items, boolean shortResult) {
    }

    /** B32 随机抽样（上架题；不足时返回全部并附 short 标志——05 B32，专用响应 QuestionSampleResult）。 */
    public SampleResult questionsSample(String position, Long categoryId, Integer difficulty,
                                        Integer count) {
        if (count == null || count < 1 || count > MAX_SAMPLE_COUNT) {
            throw new BizException(ErrorCode.G0101);
        }
        Position positionEntity = position == null || position.isBlank()
                ? null : taxonomyService.resolvePosition(position);
        if (position != null && !position.isBlank() && positionEntity == null) {
            return new SampleResult(List.of(), true);   // 未知岗位：空结果 + short=true
        }
        List<Question> sampled = questionMapper.sampleRandom(
                positionEntity != null ? positionEntity.getId() : null, categoryId, difficulty, count);
        if (sampled.isEmpty()) {
            // 无命中（如目标岗位无上架题）：空数组 + short=true（不足语义显式化，避免空集合 IN()）
            return new SampleResult(List.of(), true);
        }
        Map<Long, Category> categories = categoryMapper.selectBatchIds(
                        sampled.stream().map(Question::getCategoryId).distinct().toList()).stream()
                .collect(Collectors.toMap(Category::getId, Function.identity()));
        List<QuestionSnapDTO> items = sampled.stream().map(q -> {
            Category category = categories.get(q.getCategoryId());
            return new QuestionSnapDTO(q.getId(), q.getTitle(), q.getDifficulty(),
                    positionEntity != null ? positionEntity.getCode() : null,
                    q.getCategoryId(), category != null ? category.getName() : null,
                    q.getStatus());
        }).toList();
        return new SampleResult(items, items.size() < count);
    }

    /** B33 统计汇总（svc-admin O1 六卡数据源）。 */
    public BankStatsSummaryDTO statsSummary() {
        long total = questionMapper.selectCount(null);
        // B33 byPosition：全部岗位先补零位（无上架题也须出键，svc-admin 六卡按岗位渲染）
        Map<String, Long> byPosition = new LinkedHashMap<>();
        Map<Long, String> codes = positionMapper.selectList(null).stream()
                .collect(Collectors.toMap(Position::getId, Position::getCode));
        codes.values().forEach(code -> byPosition.put(code, 0L));
        for (Map<String, Object> row : questionMapper.countLiveByPosition()) {
            Long pid = ((Number) row.get("pid")).longValue();
            String code = codes.get(pid);
            if (code != null) {
                byPosition.put(code, ((Number) row.get("cnt")).longValue());
            }
        }
        long pendingQc = qcIssueStatsPort.countPending();
        long blockingQc = qcIssueStatsPort.countBlockingPending();
        long draftCount = questionMapper.selectCount(new LambdaQueryWrapper<Question>()
                .eq(Question::getStatus, 2));
        LocalDate today = LocalDate.now();
        long todayImported = importBatchMapper.selectList(new LambdaQueryWrapper<ImportBatch>()
                        .eq(ImportBatch::getDryRun, 0)
                        .ge(ImportBatch::getCreatedAt, today.atStartOfDay())).stream()
                .mapToLong(b -> (b.getInsertCount() == null ? 0 : b.getInsertCount())
                        + (b.getUpdateCount() == null ? 0 : b.getUpdateCount()))
                .sum();
        return new BankStatsSummaryDTO(total, byPosition, pendingQc, blockingQc, draftCount, todayImported);
    }

    /** B34 新增题目趋势（含 0 填充连续日期序列，svc-admin O2 图表直用；days≤90 → G0101）。 */
    public List<BankTrendDTO> statsTrend(Integer days) {
        if (days == null || days < 1 || days > MAX_TREND_DAYS) {
            throw new BizException(ErrorCode.G0101);
        }
        LocalDate today = LocalDate.now();
        LocalDate start = today.minusDays(days - 1L);
        QueryWrapper<Question> wrapper = new QueryWrapper<>();
        wrapper.select("DATE(created_at) AS stat_date", "COUNT(*) AS cnt")
                .ge("created_at", start.atStartOfDay())
                .groupBy("stat_date");
        Map<String, Long> counts = questionMapper.selectMaps(wrapper).stream()
                .collect(Collectors.toMap(
                        row -> String.valueOf(row.get("stat_date")),
                        row -> ((Number) row.get("cnt")).longValue(),
                        (a, b) -> a,
                        HashMap::new));
        List<BankTrendDTO> trend = new ArrayList<>(days);
        for (int i = 0; i < days; i++) {
            String date = DATE_FORMAT.format(start.plusDays(i));
            trend.add(new BankTrendDTO(date, counts.getOrDefault(date, 0L)));
        }
        return trend;
    }

    static List<Long> parseIds(String ids) {
        if (ids == null || ids.isBlank()) {
            throw new BizException(ErrorCode.G0101);
        }
        List<Long> result = new ArrayList<>();
        for (String part : ids.split(",")) {
            String token = part.trim();
            if (token.isEmpty()) {
                continue;
            }
            try {
                long id = Long.parseLong(token);
                if (id <= 0) {
                    throw new NumberFormatException();
                }
                result.add(id);
            } catch (NumberFormatException e) {
                throw new BizException(ErrorCode.G0101);
            }
            if (result.size() > MAX_BATCH_IDS) {
                throw new BizException(ErrorCode.G0101);
            }
        }
        return result;
    }
}
