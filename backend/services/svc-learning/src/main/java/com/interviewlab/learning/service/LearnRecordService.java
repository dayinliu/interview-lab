package com.interviewlab.learning.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.interviewlab.api.contract.dto.QuestionBriefDTO;
import com.interviewlab.api.contract.dto.QuestionSnapDTO;
import com.interviewlab.common.web.BizException;
import com.interviewlab.common.web.ErrorCode;
import com.interviewlab.common.web.PageReq;
import com.interviewlab.common.web.PageVO;
import com.interviewlab.learning.dto.QuestionLearnVO;
import com.interviewlab.learning.dto.QuestionStateVO;
import com.interviewlab.learning.dto.RecordVO;
import com.interviewlab.learning.entity.Favorite;
import com.interviewlab.learning.entity.LearnRecord;
import com.interviewlab.learning.entity.Note;
import com.interviewlab.learning.entity.WrongBook;
import com.interviewlab.learning.integration.BankQuestionGateway;
import com.interviewlab.learning.mapper.FavoriteMapper;
import com.interviewlab.learning.mapper.LearnRecordMapper;
import com.interviewlab.learning.mapper.NoteMapper;
import com.interviewlab.learning.mapper.WrongBookMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 学习进度（05 §5.4.4 L1/L5/L6/L7/L20）。
 *
 * <p><b>D1 修复（06 §2 必测）</b>：L6 改状态绝不触碰 read_count/last_read_at；
 * read_count 唯一递增入口为 L7 read。更新一律走<b>显式列 update</b>（不整行回写），
 * 并发 L6 与 L7 交错时互不覆盖：L7 为原子 {@code SET read_count=read_count+1}
 * （并发不丢计数），L6/upsert 只写 status/learned_at。</p>
 *
 * <p><b>L1 口径（契约增补 questionBriefs 后，2026-12-29）</b>：</p>
 * <ul>
 *   <li><b>unlearned</b>：bank 上架题简要分页（position/category 由 bank 侧<b>过滤先于分页</b>）
 *       ∖ 本地 status∈{1,2} 记录——<b>无记录的题计入未学习</b>；total 为过滤后准确总数
 *       （全量扫描非当前页推断，扫描上限 {@code l1-bank-scan-cap} 超量截断 WARN）；
 *       bank 降级 → 回落本地显式 status=0 记录（降级渲染，WARN）；</li>
 *   <li><b>learned/reviewing</b>：本地记录（status 过滤）∪ questionBriefs 富化出完整
 *       简要字段；题目已下架（briefs 无命中）→ 本地快照降级渲染（不伪造空字段）；
 *       category 过滤按 brief 的 categorySlug 精确匹配（快照无 slug 的降级行不参与
 *       category 过滤）；过滤先于分页，total 准确；分页内按记录序（updated_at DESC）；</li>
 *   <li><b>批量避免 N+1</b>：bank 侧按页批量（每页 ≤100），全程每页一次 Feign，
 *       无逐题调用。</li>
 * </ul>
 */
@Service
public class LearnRecordService {

    private static final Logger log = LoggerFactory.getLogger(LearnRecordService.class);

    /** 学习状态枚举（0 未学 / 1 已掌握 / 2 待复习）。 */
    public static final int STATUS_UNLEARNED = 0;
    public static final int STATUS_LEARNED = 1;
    public static final int STATUS_REVIEWING = 2;

    private final LearnRecordMapper learnRecordMapper;
    private final FavoriteMapper favoriteMapper;
    private final WrongBookMapper wrongBookMapper;
    private final NoteMapper noteMapper;
    private final BankQuestionGateway bankQuestionGateway;
    private final com.interviewlab.learning.config.LearningProperties properties;
    /** 惰性查找断开构造环（ReviewService→LearnRecordService 复用 upsert 同步），
     * L6 status=2 的 SRS 入队仍与改状态同一事务。 */
    private final org.springframework.beans.factory.ObjectProvider<ReviewService> reviewServiceProvider;

    public LearnRecordService(LearnRecordMapper learnRecordMapper, FavoriteMapper favoriteMapper,
                              WrongBookMapper wrongBookMapper, NoteMapper noteMapper,
                              BankQuestionGateway bankQuestionGateway,
                              com.interviewlab.learning.config.LearningProperties properties,
                              org.springframework.beans.factory.ObjectProvider<ReviewService> reviewServiceProvider) {
        this.learnRecordMapper = learnRecordMapper;
        this.favoriteMapper = favoriteMapper;
        this.wrongBookMapper = wrongBookMapper;
        this.noteMapper = noteMapper;
        this.bankQuestionGateway = bankQuestionGateway;
        this.properties = properties;
        this.reviewServiceProvider = reviewServiceProvider;
    }

    /** L5 记录分页（status 0/1/2 可选非法 L1101；position 快照过滤）。 */
    public PageVO<RecordVO> page(long userId, PageReq pageReq, Integer status, String position) {
        if (status != null && (status < STATUS_UNLEARNED || status > STATUS_REVIEWING)) {
            throw new BizException(ErrorCode.L1101);
        }
        LambdaQueryWrapper<LearnRecord> wrapper = new LambdaQueryWrapper<LearnRecord>()
                .eq(LearnRecord::getUserId, userId)
                .eq(status != null, LearnRecord::getStatus, status)
                .eq(position != null && !position.isBlank(), LearnRecord::getPositionCode, position)
                .orderByDesc(LearnRecord::getUpdatedAt)
                .orderByDesc(LearnRecord::getId);
        Page<LearnRecord> page = learnRecordMapper.selectPage(new Page<>(pageReq.getPage(), pageReq.getSize()), wrapper);
        List<RecordVO> list = page.getRecords().stream()
                .map(r -> new RecordVO(r.getQuestionId(), r.getQTitle(), r.getQDifficulty(),
                        r.getPositionCode(), r.getStatus(), r.getReadCount(), r.getLastReadAt()))
                .toList();
        return PageVO.of(list, page.getTotal(), pageReq);
    }

    /**
     * L6 改状态（D1：不增 readCount；status→2 时确保 SRS 计划存在；迁移到 1 落 learned_at）。
     */
    @Transactional
    public void setStatus(long userId, long questionId, Integer status) {
        if (status == null || status < STATUS_UNLEARNED || status > STATUS_REVIEWING) {
            throw new BizException(ErrorCode.L1101);
        }
        QuestionSnapDTO snap = bankQuestionGateway.requireOnShelf(questionId);
        LearnRecord record = findByUserAndQuestion(userId, questionId);
        LocalDateTime now = LocalDateTime.now();
        if (record == null) {
            record = new LearnRecord();
            record.setUserId(userId);
            record.setQuestionId(questionId);
            record.setQTitle(snap.title());
            record.setQDifficulty(snap.difficulty());
            record.setPositionCode(snap.positionCode());
            record.setStatus(status);
            record.setReadCount(0);
            if (status == STATUS_LEARNED) {
                record.setLearnedAt(now);
            }
            learnRecordMapper.insert(record);
        } else {
            // D1 核心：显式列更新，只写 status/learned_at，绝不触碰 readCount/lastReadAt
            // （整行回写会把并发 L7 刚递增的 read_count 用旧值覆盖回去）
            learnRecordMapper.update(null, new LambdaUpdateWrapper<LearnRecord>()
                    .eq(LearnRecord::getId, record.getId())
                    .set(LearnRecord::getStatus, status)
                    .set(status == STATUS_LEARNED && record.getLearnedAt() == null,
                            LearnRecord::getLearnedAt, now));
        }
        if (status == STATUS_REVIEWING) {
            // 显式「待复习」→ SRS 入队（stage 1，立即到期进今日队列）
            reviewServiceProvider.getObject().ensurePlan(userId, snap);
        }
    }

    /** L7 阅读计数（唯一递增入口：原子 {@code read_count=read_count+1}、last_read_at=now；状态不动）。 */
    @Transactional
    public ReadOutcome read(long userId, long questionId) {
        QuestionSnapDTO snap = bankQuestionGateway.requireOnShelf(questionId);
        LearnRecord record = findByUserAndQuestion(userId, questionId);
        LocalDateTime now = LocalDateTime.now();
        if (record == null) {
            record = new LearnRecord();
            record.setUserId(userId);
            record.setQuestionId(questionId);
            record.setQTitle(snap.title());
            record.setQDifficulty(snap.difficulty());
            record.setPositionCode(snap.positionCode());
            record.setStatus(STATUS_UNLEARNED);
            record.setReadCount(1);
            record.setLastReadAt(now);
            try {
                learnRecordMapper.insert(record);
                return new ReadOutcome(1);
            } catch (DuplicateKeyException e) {
                // 并发首读竞窗兜底（uk_user_question）：行已被并发请求创建 → 转入原子自增。
                // 重查必须用锁定读（FOR UPDATE）：REPEATABLE READ 下普通 SELECT 沿用
                // 事务快照，看不到并发事务刚提交的行
                record = learnRecordMapper.selectOne(new LambdaQueryWrapper<LearnRecord>()
                        .eq(LearnRecord::getUserId, userId)
                        .eq(LearnRecord::getQuestionId, questionId)
                        .last("FOR UPDATE"));
                if (record == null) {
                    throw e;
                }
            }
        }
        // 原子自增（修复并发读-改-写丢计数）：计数递增不下推 Java 侧
        learnRecordMapper.update(null, new LambdaUpdateWrapper<LearnRecord>()
                .eq(LearnRecord::getId, record.getId())
                .setSql("read_count = read_count + 1")
                .set(LearnRecord::getLastReadAt, now));
        // 返回值读回（自增后的权威计数）
        LearnRecord fresh = learnRecordMapper.selectById(record.getId());
        return new ReadOutcome(fresh != null && fresh.getReadCount() != null ? fresh.getReadCount() : 1);
    }

    /** L1 学习状态联合列表（口径见类注）。 */
    public PageVO<QuestionLearnVO> pageByLearnStatus(long userId, PageReq pageReq, String learnStatus,
                                                     String position, String category) {
        int status = parseLearnStatus(learnStatus);
        if (status == STATUS_UNLEARNED) {
            return unlearnedPage(userId, pageReq, position, category);
        }
        return recordedPage(userId, pageReq, status, position, category, learnStatus);
    }

    /** L1 unlearned：bank 上架题（bank 侧过滤先于分页）∖ 本地已学/待复习记录。 */
    private PageVO<QuestionLearnVO> unlearnedPage(long userId, PageReq pageReq, String position, String category) {
        Set<Long> activeRecorded = new HashSet<>();
        for (LearnRecord record : learnRecordMapper.selectList(new LambdaQueryWrapper<LearnRecord>()
                .eq(LearnRecord::getUserId, userId)
                .in(LearnRecord::getStatus, STATUS_LEARNED, STATUS_REVIEWING)
                .select(LearnRecord::getQuestionId))) {
            activeRecorded.add(record.getQuestionId());
        }

        List<QuestionLearnVO> items = new ArrayList<>();
        Map<Long, QuestionBriefDTO> briefs;
        try {
            briefs = scanBriefs(position, category);
        } catch (BizException e) {
            // bank 降级：回落本地显式 status=0 记录（降级渲染，如实标注快照字段）
            log.warn("[learning] L1 unlearned bank 降级，回落本地显式未学记录");
            briefs = null;
        }
        if (briefs == null) {
            for (LearnRecord record : learnRecordMapper.selectList(new LambdaQueryWrapper<LearnRecord>()
                    .eq(LearnRecord::getUserId, userId)
                    .eq(LearnRecord::getStatus, STATUS_UNLEARNED)
                    .eq(position != null && !position.isBlank(), LearnRecord::getPositionCode, position)
                    .orderByDesc(LearnRecord::getUpdatedAt))) {
                items.add(snapshotVo(record, "unlearned"));
            }
            return pageInMemory(items, pageReq);
        }
        for (QuestionBriefDTO brief : briefs.values()) {
            if (activeRecorded.contains(brief.id())) {
                continue; // 过滤先于分页：已学/待复习题不计入 unlearned
            }
            items.add(briefVo(brief, "unlearned"));
        }
        return pageInMemory(items, pageReq);
    }

    /** L1 learned/reviewing：本地记录 ∪ questionBriefs 富化（降级快照渲染）。 */
    private PageVO<QuestionLearnVO> recordedPage(long userId, PageReq pageReq, int status, String position,
                                                 String category, String learnStatus) {
        List<LearnRecord> records = learnRecordMapper.selectList(new LambdaQueryWrapper<LearnRecord>()
                .eq(LearnRecord::getUserId, userId)
                .eq(LearnRecord::getStatus, status)
                .eq(position != null && !position.isBlank(), LearnRecord::getPositionCode, position)
                .orderByDesc(LearnRecord::getUpdatedAt)
                .orderByDesc(LearnRecord::getId));

        Map<Long, QuestionBriefDTO> briefs;
        try {
            briefs = scanBriefs(position, null);
        } catch (BizException e) {
            log.warn("[learning] L1 富化 bank 降级，回落本地快照渲染");
            briefs = new LinkedHashMap<>();
        }

        List<QuestionLearnVO> items = new ArrayList<>(records.size());
        for (LearnRecord record : records) {
            QuestionBriefDTO brief = briefs.get(record.getQuestionId());
            if (category != null && !category.isBlank()) {
                // category（slug）过滤：brief 缺失（已下架降级行）无法匹配 → 不计入
                if (brief == null || !category.equals(brief.categorySlug())) {
                    continue;
                }
            }
            items.add(brief != null ? briefVo(brief, learnStatus) : snapshotVo(record, learnStatus));
        }
        return pageInMemory(items, pageReq);
    }

    /** L20 个人学习态（bank 零依赖：只读本地个人表）。 */
    public QuestionStateVO state(long userId, long questionId) {
        LearnRecord record = findByUserAndQuestion(userId, questionId);
        boolean favorited = favoriteMapper.selectCount(new QueryWrapper<Favorite>()
                .eq("user_id", userId).eq("question_id", questionId)) > 0;
        boolean inWrong = wrongBookMapper.selectCount(new QueryWrapper<WrongBook>()
                .eq("user_id", userId).eq("question_id", questionId).eq("resolved", 0)) > 0;
        boolean hasNote = noteMapper.selectCount(new QueryWrapper<Note>()
                .eq("user_id", userId).eq("question_id", questionId)) > 0;
        return new QuestionStateVO(
                record != null ? record.getStatus() : STATUS_UNLEARNED,
                record != null && record.getReadCount() != null ? record.getReadCount() : 0,
                favorited, inWrong, hasNote);
    }

    /** 全量取用户记录（L16/L17/L18 聚合用）。 */
    public List<LearnRecord> listByUser(long userId) {
        return learnRecordMapper.selectList(new LambdaQueryWrapper<LearnRecord>()
                .eq(LearnRecord::getUserId, userId));
    }

    public LearnRecord findByUserAndQuestion(long userId, long questionId) {
        return learnRecordMapper.selectOne(new LambdaQueryWrapper<LearnRecord>()
                .eq(LearnRecord::getUserId, userId)
                .eq(LearnRecord::getQuestionId, questionId));
    }

    /** 最近未掌握且有阅读动作的记录（L17 continueQuestion）。 */
    public LearnRecord latestUnmastered(long userId) {
        return learnRecordMapper.selectList(new LambdaQueryWrapper<LearnRecord>()
                        .eq(LearnRecord::getUserId, userId)
                        .in(LearnRecord::getStatus, STATUS_UNLEARNED, STATUS_REVIEWING)
                        .isNotNull(LearnRecord::getLastReadAt)
                        .orderByDesc(LearnRecord::getLastReadAt)
                        .last("LIMIT 1"))
                .stream().findFirst().orElse(null);
    }

    /** 供 L9/L10（错题 D3）复用的快照同步：upsert status，绝不触碰 readCount（D1）。 */
    @Transactional
    public void upsertStatusForSnapshot(long userId, QuestionSnapDTO snap, int status, boolean stampLearned) {
        LearnRecord record = findByUserAndQuestion(userId, snap.id());
        LocalDateTime now = LocalDateTime.now();
        if (record == null) {
            record = new LearnRecord();
            record.setUserId(userId);
            record.setQuestionId(snap.id());
            record.setQTitle(snap.title());
            record.setQDifficulty(snap.difficulty());
            record.setPositionCode(snap.positionCode());
            record.setStatus(status);
            record.setReadCount(0);
            if (stampLearned) {
                record.setLearnedAt(now);
            }
            learnRecordMapper.insert(record);
            return;
        }
        // 显式列更新（同 setStatus）：只写 status/learned_at，不覆盖并发 L7 的计数
        learnRecordMapper.update(null, new LambdaUpdateWrapper<LearnRecord>()
                .eq(LearnRecord::getId, record.getId())
                .set(LearnRecord::getStatus, status)
                .set(stampLearned && record.getLearnedAt() == null, LearnRecord::getLearnedAt, now));
    }

    /** 解析 L1 learnStatus 枚举（unlearned/learned/reviewing），非法 → L1101。 */
    public static int parseLearnStatus(String learnStatus) {
        if (learnStatus == null || learnStatus.isBlank()) {
            throw new BizException(ErrorCode.L1101);
        }
        return switch (learnStatus) {
            case "unlearned" -> STATUS_UNLEARNED;
            case "learned" -> STATUS_LEARNED;
            case "reviewing" -> STATUS_REVIEWING;
            default -> throw new BizException(ErrorCode.L1101);
        };
    }

    /**
     * bank 上架题简要分页扫描（批量避免 N+1：每页一次 Feign，size=100）。
     * 过滤先于分页的数据面：全量收集后在内存过滤/分页，total 准确。
     * 超过 {@code l1-bank-scan-cap} <b>硬上限截断</b>（收集循环内即时止损，收集量
     * 不越过 cap）并 WARN——total/分页均为截断宇宙口径（类注 L1 口径已声明）。
     * bank 降级 → 抛 G5301（调用方降级）。
     */
    private Map<Long, QuestionBriefDTO> scanBriefs(String position, String category) {
        int cap = properties.getL1BankScanCap();
        LinkedHashMap<Long, QuestionBriefDTO> out = new LinkedHashMap<>();
        long total = 0;
        int page = 1;
        while (true) {
            PageVO<QuestionBriefDTO> pageData = bankQuestionGateway.briefsPage(position, category,
                    page, BankQuestionGateway.BRIEFS_PAGE_SIZE);
            List<QuestionBriefDTO> list = pageData.getList() == null ? List.of() : pageData.getList();
            total = pageData.getTotal();
            boolean capReached = false;
            for (QuestionBriefDTO brief : list) {
                if (out.size() >= cap) {
                    capReached = true;
                    break;
                }
                if (brief != null && brief.id() != null) {
                    out.put(brief.id(), brief);
                }
            }
            if (capReached) {
                // 截断为硬上限：cap 之后的条目不再收集（不越限多收一页）
                log.warn("[learning] L1 briefs 扫描超上限截断: collected={}, cap={}, bankTotal={}",
                        out.size(), cap, total);
                break;
            }
            if (list.isEmpty() || out.size() >= total || (long) page * BankQuestionGateway.BRIEFS_PAGE_SIZE >= total) {
                break;
            }
            page++;
        }
        return out;
    }

    /** brief → VO（完整简要字段 + learnStatus）。 */
    private static QuestionLearnVO briefVo(QuestionBriefDTO brief, String learnStatus) {
        return new QuestionLearnVO(brief.id(), brief.title(), brief.difficulty(), brief.frequency(),
                brief.tags(), brief.enterpriseTags(), brief.positionCode(), brief.categorySlug(),
                brief.knowledgeSlug(), brief.viewCount(), learnStatus);
    }

    /** 本地快照降级 VO（仅快照三字段，其余如实 null）。 */
    private static QuestionLearnVO snapshotVo(LearnRecord record, String learnStatus) {
        return new QuestionLearnVO(record.getQuestionId(), record.getQTitle(), record.getQDifficulty(),
                null, null, null, record.getPositionCode(), null, null, null, learnStatus);
    }

    /** 内存分页（过滤先于分页后的承载，PageVO 形制与 SQL 分页一致）。 */
    private static PageVO<QuestionLearnVO> pageInMemory(List<QuestionLearnVO> items, PageReq pageReq) {
        int from = (int) Math.min(pageReq.offset(), items.size());
        int to = (int) Math.min(pageReq.offset() + pageReq.getSize(), items.size());
        return PageVO.of(items.subList(from, to), items.size(), pageReq);
    }

    /** L7 返回值载体。 */
    public record ReadOutcome(int readCount) {
    }
}
