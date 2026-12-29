package com.interviewlab.exam.service;

import com.interviewlab.api.contract.dto.QuestionSnapDTO;
import com.interviewlab.exam.dto.PaperCreateReq;
import com.interviewlab.exam.entity.PaperQuestion;
import com.interviewlab.exam.integration.BankPaperGateway;
import com.interviewlab.exam.integration.PositionCodeResolver;
import com.interviewlab.common.web.BizException;
import com.interviewlab.common.web.ErrorCode;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * 组卷装配器（E10/E11/E12 的题源校验与快照落行）。
 *
 * <p>「创建即校验题源充足」（05 E10）：逐条目经 B32 抽样（M2 B32 short 适配），
 * 跨条目去重（uk_paper_question），任一条目不足 → 400 E1101 并<b>指明缺口明细</b>
 * （条目序号/分类/难度/需n实m），不落任何行。bank 降级 fail-fast → 503 G5301。</p>
 *
 * <p><b>跨条目去重补足（rev-arch F3 修复）</b>：条目间筛选宇宙重叠时，逐条目
 * 独立抽样会把后一条目命中的重复题丢弃而误报「题源不足」。修复：每轮按
 * {@code 剩余数 + 已占用数} <b>超量请求</b>（单次不越过 B32 上限 50，超出分轮
 * 补抽，重抽上限 {@link #MAX_SAMPLE_ROUNDS} 轮防池耗尽空转），本地截断去重后
 * 判定 {@code accepted < count} 才计缺口——「需 n 实 m」必为真实缺口；零进展
 * 即停（随机抽尽重复）。B32 契约语义不变（每次仍是普通 sample，short 标志不再
 * 作为缺口判定依据——超量请求下 short 仅代表本轮不满额）。附带收口：单条目
 * count 大于 B32 单次上限时自动分轮（此前 51~100 会触发 bank 护栏 503）。</p>
 */
@Component
public class PaperAssembler {

    /** 时长下界（分钟）。 */
    public static final int MIN_DURATION = 5;
    /** 时长上界（分钟）。 */
    public static final int MAX_DURATION = 300;
    /** 单条目数量上界。 */
    public static final int MAX_ITEM_COUNT = 100;
    /** 单卷总题量上界。 */
    public static final int MAX_TOTAL_COUNT = 200;
    /** B32 单次抽样上限（svc-bank MAX_SAMPLE_COUNT=50 冻结护栏，调用侧同界）。 */
    public static final int B32_MAX_SAMPLE_COUNT = 50;
    /** 单条目补抽轮数上限（跨条目去重补足的重抽界，防池耗尽空转放大 Feign 量）。 */
    public static final int MAX_SAMPLE_ROUNDS = 4;

    private final BankPaperGateway bankPaperGateway;
    private final PositionCodeResolver positionCodeResolver;

    public PaperAssembler(BankPaperGateway bankPaperGateway, PositionCodeResolver positionCodeResolver) {
        this.bankPaperGateway = bankPaperGateway;
        this.positionCodeResolver = positionCodeResolver;
    }

    /** 装配产物（岗位 code + 题行；E10/E12 落卷一次取齐，免二次校验/二次 Feign）。 */
    public record Assembled(String positionCode, List<PaperQuestion> questions) {
    }

    /**
     * 校验请求并抽样：返回待落行的试卷题目快照（sort_order 全卷连续）。
     * 任何缺口 → E1101（消息含缺口明细）。
     */
    public List<PaperQuestion> assemble(long positionId, PaperCreateReq req) {
        return assembleWithPosition(positionId, req).questions();
    }

    /** 校验 + 岗位解析 + 抽样一次完成（rev-qual F12：调用方不再重复 validate/resolve）。 */
    public Assembled assembleWithPosition(long positionId, PaperCreateReq req) {
        validate(positionId, req);
        String positionCode = positionCodeResolver.requireCode(positionId);
        return new Assembled(positionCode, sampleAll(positionCode, req));
    }

    private List<PaperQuestion> sampleAll(String positionCode, PaperCreateReq req) {
        List<PaperCreateReq.ConfigItem> items = req.config().items();
        int requested = items.stream().mapToInt(PaperCreateReq.ConfigItem::count).sum();

        // 逐条目抽样（超量请求 + 分轮补抽）+ 跨条目去重（同题命中多条目时保留首条）
        List<PaperQuestion> collected = new ArrayList<>(requested);
        Set<Long> usedQuestionIds = new HashSet<>();
        List<String> shortages = new ArrayList<>();
        int sortOrder = 1;
        for (int i = 0; i < items.size(); i++) {
            PaperCreateReq.ConfigItem item = items.get(i);
            int accepted = 0;
            for (int round = 0; round < MAX_SAMPLE_ROUNDS && accepted < item.count(); round++) {
                // 超量请求：为本条目多要「已占用题数」份（上限 50 内），重叠宇宙下去重后仍可补足
                int outstanding = item.count() - accepted;
                int ask = Math.min(outstanding + usedQuestionIds.size(), B32_MAX_SAMPLE_COUNT);
                BankPaperGateway.SampleResult sampled = bankPaperGateway.sample(
                        positionCode, item.categoryId(), item.difficulty(), ask);
                int before = accepted;
                for (QuestionSnapDTO snap : sampled.items()) {
                    if (accepted >= item.count()) {
                        break; // 截断：本条目只收 count 道，超量响应去重后不越界
                    }
                    if (snap.id() == null || !usedQuestionIds.add(snap.id())) {
                        continue; // 跨条目重复 → 丢弃（唯一键防重）
                    }
                    collected.add(toRow(snap, sortOrder++));
                    accepted++;
                }
                if (accepted >= item.count()) {
                    break; // 本条目已补足
                }
                if (accepted == before) {
                    break; // 本轮零新题（宇宙去重后用尽）→ 不再空转，据实计缺口
                }
            }
            if (accepted < item.count()) {
                shortages.add(describeShortage(i + 1, item, accepted));
            }
        }
        if (!shortages.isEmpty() || collected.size() < requested) {
            // 不足 400 E1101 指明缺口（05 E10 契约；逐条目判定保证 shortages 与缺口一一对应）
            throw new BizException(ErrorCode.E1101, "题源不足：" + String.join("；", shortages));
        }
        return collected;
    }

    /** 请求结构校验（E1101 组卷配置不合法：数量/分类/时长越界、mode 枚举外）。 */
    public void validate(long positionId, PaperCreateReq req) {
        if (req.positionId() == null || req.positionId() <= 0) {
            throw new BizException(ErrorCode.E1101, "组卷配置不合法：positionId 缺失");
        }
        String mode = req.mode() == null ? "CUSTOM" : req.mode();
        if (!"RANDOM".equals(mode) && !"CUSTOM".equals(mode)) {
            throw new BizException(ErrorCode.E1101, "组卷配置不合法：mode 仅允许 RANDOM/CUSTOM");
        }
        if (req.config() == null) {
            throw new BizException(ErrorCode.E1101, "组卷配置不合法：config 缺失");
        }
        Integer duration = req.config().durationMin();
        if (duration == null || duration < MIN_DURATION || duration > MAX_DURATION) {
            throw new BizException(ErrorCode.E1101,
                    "组卷配置不合法：durationMin 允许 " + MIN_DURATION + "~" + MAX_DURATION);
        }
        List<PaperCreateReq.ConfigItem> items = req.config().items();
        if (items == null || items.isEmpty()) {
            throw new BizException(ErrorCode.E1101, "组卷配置不合法：items 不能为空");
        }
        int total = 0;
        for (int i = 0; i < items.size(); i++) {
            PaperCreateReq.ConfigItem item = items.get(i);
            if (item.count() == null || item.count() < 1 || item.count() > MAX_ITEM_COUNT) {
                throw new BizException(ErrorCode.E1101,
                        "组卷配置不合法：第 " + (i + 1) + " 条目 count 允许 1~" + MAX_ITEM_COUNT);
            }
            if (item.difficulty() != null && (item.difficulty() < 1 || item.difficulty() > 3)) {
                throw new BizException(ErrorCode.E1101,
                        "组卷配置不合法：第 " + (i + 1) + " 条目 difficulty 仅允许 1/2/3");
            }
            if (item.categoryId() != null && item.categoryId() <= 0) {
                throw new BizException(ErrorCode.E1101,
                        "组卷配置不合法：第 " + (i + 1) + " 条目 categoryId 非法");
            }
            total += item.count();
            if (total > MAX_TOTAL_COUNT) {
                throw new BizException(ErrorCode.E1101,
                        "组卷配置不合法：单卷总题量上限 " + MAX_TOTAL_COUNT);
            }
        }
    }

    /** 模式/配置规范化（mode 缺省 CUSTOM），供落库前统一。 */
    public static String normalizedMode(PaperCreateReq req) {
        return req.mode() == null ? "CUSTOM" : req.mode();
    }

    /** B32 快照 → paper_question 行（含分类快照，E8 统计数据面）。 */
    private static PaperQuestion toRow(QuestionSnapDTO snap, int sortOrder) {
        PaperQuestion row = new PaperQuestion();
        row.setQuestionId(snap.id());
        row.setSortOrder(sortOrder);
        row.setQTitle(snap.title());
        row.setQDifficulty(snap.difficulty());
        row.setCategoryId(snap.categoryId() == null ? 0L : snap.categoryId());
        row.setCategoryName(snap.categoryName() == null ? "未分类" : snap.categoryName());
        return row;
    }

    private static String describeShortage(int index, PaperCreateReq.ConfigItem item, int accepted) {
        return "条目" + index + "（categoryId=" + item.categoryId()
                + ", difficulty=" + item.difficulty() + "）需 " + item.count() + " 实 " + accepted;
    }
}
