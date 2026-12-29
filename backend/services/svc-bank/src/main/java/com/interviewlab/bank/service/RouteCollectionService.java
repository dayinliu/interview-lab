package com.interviewlab.bank.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.interviewlab.bank.dto.AddedVO;
import com.interviewlab.bank.dto.CollectionDetailVO;
import com.interviewlab.bank.dto.CollectionSaveReq;
import com.interviewlab.bank.dto.CollectionVO;
import com.interviewlab.bank.dto.QuestionBriefVO;
import com.interviewlab.bank.dto.QuestionIdsReq;
import com.interviewlab.bank.dto.RouteDetailVO;
import com.interviewlab.bank.dto.RouteSaveReq;
import com.interviewlab.bank.dto.RouteStageSaveReq;
import com.interviewlab.bank.dto.RouteStageVO;
import com.interviewlab.bank.dto.RouteVO;
import com.interviewlab.bank.entity.Question;
import com.interviewlab.bank.entity.QuestionCollection;
import com.interviewlab.bank.entity.CollectionItem;
import com.interviewlab.bank.entity.Route;
import com.interviewlab.bank.entity.RouteStage;
import com.interviewlab.bank.entity.RouteStageItem;
import com.interviewlab.bank.mapper.CollectionItemMapper;
import com.interviewlab.bank.mapper.QuestionCollectionMapper;
import com.interviewlab.bank.mapper.QuestionMapper;
import com.interviewlab.bank.mapper.RouteMapper;
import com.interviewlab.bank.mapper.RouteStageItemMapper;
import com.interviewlab.bank.mapper.RouteStageMapper;
import com.interviewlab.common.web.BizException;
import com.interviewlab.common.web.ErrorCode;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Supplier;
import java.util.stream.Collectors;

/**
 * 学习路线与专题题单内容面（05 §5.4.2 B8~B11 用户面 + B27~B30 管理面）。
 * 内容归 bank，进度归 v2_learn（02 §8 无环：bank 永不回调 learning）。
 */
@Service
public class RouteCollectionService {

    private final RouteMapper routeMapper;
    private final RouteStageMapper routeStageMapper;
    private final RouteStageItemMapper routeStageItemMapper;
    private final QuestionCollectionMapper collectionMapper;
    private final CollectionItemMapper collectionItemMapper;
    private final QuestionMapper questionMapper;
    private final TaxonomyService taxonomyService;
    private final BriefAssembler briefAssembler;

    public RouteCollectionService(RouteMapper routeMapper, RouteStageMapper routeStageMapper,
                                  RouteStageItemMapper routeStageItemMapper,
                                  QuestionCollectionMapper collectionMapper,
                                  CollectionItemMapper collectionItemMapper, QuestionMapper questionMapper,
                                  TaxonomyService taxonomyService, BriefAssembler briefAssembler) {
        this.routeMapper = routeMapper;
        this.routeStageMapper = routeStageMapper;
        this.routeStageItemMapper = routeStageItemMapper;
        this.collectionMapper = collectionMapper;
        this.collectionItemMapper = collectionItemMapper;
        this.questionMapper = questionMapper;
        this.taxonomyService = taxonomyService;
        this.briefAssembler = briefAssembler;
    }

    // ==================== B8/B9 路线用户面 ====================

    /** B8 路线列表（position code 必填 B1101；仅上架，附 stage/question 计数位）。 */
    public List<RouteVO> listRoutes(String positionCode) {
        var position = taxonomyService.requirePositionByCode(positionCode);
        List<Route> routes = routeMapper.selectList(new LambdaQueryWrapper<Route>()
                .eq(Route::getPositionId, position.getId())
                .eq(Route::getStatus, 1)
                .orderByAsc(Route::getSortOrder).orderByAsc(Route::getId));
        List<RouteVO> out = new java.util.ArrayList<>(routes.size());
        for (Route route : routes) {
            long stageCount = routeStageMapper.selectCount(new LambdaQueryWrapper<RouteStage>()
                    .eq(RouteStage::getRouteId, route.getId()));
            long questionCount = routeStageItemMapper.selectCount(new LambdaQueryWrapper<RouteStageItem>()
                    .in(RouteStageItem::getStageId, stageIdsOf(route.getId())));
            out.add(new RouteVO(route.getId(), route.getSlug(), route.getName(), route.getDescription(),
                    route.getLevel(), route.getEstDays(), stageCount, questionCount));
        }
        return out;
    }

    /** B9 路线详情：{route, stages:[{id,name,goal,items:[Brief]}]}（仅上架题渲染）。 */
    public RouteDetailVO routeDetail(String slug) {
        Route route = routeMapper.selectOne(new LambdaQueryWrapper<Route>()
                .eq(Route::getSlug, slug)
                .eq(Route::getStatus, 1)
                .orderByAsc(Route::getId)
                .last("LIMIT 1"));
        if (route == null) {
            throw new BizException(ErrorCode.B3103);
        }
        return assembleRoute(route);
    }

    public List<RouteDetailVO> liveRoutes(String ids) {
        List<Long> keys = BankInternalService.parseIds(ids);
        if (keys.isEmpty()) {
            return List.of();
        }
        return routeMapper.selectList(new LambdaQueryWrapper<Route>()
                        .in(Route::getId, keys).eq(Route::getStatus, 1).orderByAsc(Route::getId))
                .stream().map(this::assembleRoute).toList();
    }

    private RouteDetailVO assembleRoute(Route route) {
        List<RouteStage> stages = routeStageMapper.selectList(new LambdaQueryWrapper<RouteStage>()
                .eq(RouteStage::getRouteId, route.getId())
                .orderByAsc(RouteStage::getSortOrder).orderByAsc(RouteStage::getId));
        List<RouteStageVO> stageVOs = new java.util.ArrayList<>(stages.size());
        for (RouteStage stage : stages) {
            List<RouteStageItem> items = routeStageItemMapper.selectList(
                    new LambdaQueryWrapper<RouteStageItem>()
                            .eq(RouteStageItem::getStageId, stage.getId())
                            .orderByAsc(RouteStageItem::getSortOrder).orderByAsc(RouteStageItem::getId));
            List<QuestionBriefVO> briefs = assembleLive(items.stream()
                    .map(RouteStageItem::getQuestionId).toList());
            stageVOs.add(new RouteStageVO(stage.getId(), stage.getName(), stage.getGoal(), briefs));
        }
        RouteVO routeVO = new RouteVO(route.getId(), route.getSlug(), route.getName(), route.getDescription(),
                route.getLevel(), route.getEstDays(), stages.size(),
                stageVOs.stream().mapToLong(s -> s.items().size()).sum());
        return new RouteDetailVO(routeVO, stageVOs);
    }

    // ==================== B10/B11 题单用户面 ====================

    /** B10 题单列表（仅上架，附题目计数位）。 */
    public List<CollectionVO> listCollections(String positionCode) {
        var position = taxonomyService.requirePositionByCode(positionCode);
        List<QuestionCollection> collections = collectionMapper.selectList(
                new LambdaQueryWrapper<QuestionCollection>()
                        .eq(QuestionCollection::getPositionId, position.getId())
                        .eq(QuestionCollection::getStatus, 1)
                        .orderByAsc(QuestionCollection::getSortOrder).orderByAsc(QuestionCollection::getId));
        return collections.stream().map(c -> new CollectionVO(c.getId(), c.getSlug(), c.getName(),
                c.getDescription(), collectionItemMapper.selectCount(new LambdaQueryWrapper<CollectionItem>()
                .eq(CollectionItem::getCollectionId, c.getId())))).toList();
    }

    /** B11 题单详情（仅上架题渲染；B3103）。 */
    public CollectionDetailVO collectionDetail(String slug) {
        QuestionCollection collection = collectionMapper.selectOne(new LambdaQueryWrapper<QuestionCollection>()
                .eq(QuestionCollection::getSlug, slug)
                .eq(QuestionCollection::getStatus, 1)
                .orderByAsc(QuestionCollection::getId)
                .last("LIMIT 1"));
        if (collection == null) {
            throw new BizException(ErrorCode.B3103);
        }
        List<CollectionItem> items = collectionItemMapper.selectList(new LambdaQueryWrapper<CollectionItem>()
                .eq(CollectionItem::getCollectionId, collection.getId())
                .orderByAsc(CollectionItem::getSortOrder).orderByAsc(CollectionItem::getId));
        List<QuestionBriefVO> briefs = assembleLive(items.stream().map(CollectionItem::getQuestionId).toList());
        CollectionVO vo = new CollectionVO(collection.getId(), collection.getSlug(), collection.getName(),
                collection.getDescription(), briefs.size());
        return new CollectionDetailVO(vo, briefs);
    }

    // ==================== B27 路线管理 ====================

    @Transactional
    public Long createRoute(RouteSaveReq req) {
        taxonomyService.requirePositionById(req.positionId());
        Route route = new Route();
        route.setPositionId(req.positionId());
        applyRoute(route, req);
        route.setStatus(1);
        insertSafely(() -> routeMapper.insert(route));
        return route.getId();
    }

    @Transactional
    public void updateRoute(long id, RouteSaveReq req) {
        Route route = requireRoute(id);
        applyRoute(route, req);
        updateSafely(() -> routeMapper.updateById(route));
    }

    @Transactional
    public void updateRouteStatus(long id, int status) {
        Route route = requireRoute(id);
        route.setStatus(status);
        routeMapper.updateById(route);
    }

    private void applyRoute(Route route, RouteSaveReq req) {
        route.setName(req.name());
        route.setSlug(req.slug());
        route.setDescription(req.description());
        route.setLevel(req.level() == null ? 2 : req.level());
        route.setEstDays(req.estDays() == null ? 30 : req.estDays());
        route.setCover(req.cover());
        if (req.sortOrder() != null) {
            route.setSortOrder(req.sortOrder());
        }
    }

    // ==================== B28 阶段管理 ====================

    @Transactional
    public Long createStage(long routeId, RouteStageSaveReq req) {
        requireRoute(routeId);
        RouteStage stage = new RouteStage();
        stage.setRouteId(routeId);
        stage.setName(req.name());
        stage.setDescription(req.description());
        stage.setGoal(req.goal());
        stage.setSortOrder(req.sortOrder() == null ? 0 : req.sortOrder());
        routeStageMapper.insert(stage);
        return stage.getId();
    }

    @Transactional
    public void updateStage(long stageId, RouteStageSaveReq req) {
        RouteStage stage = requireStage(stageId);
        stage.setName(req.name());
        stage.setDescription(req.description());
        stage.setGoal(req.goal());
        if (req.sortOrder() != null) {
            stage.setSortOrder(req.sortOrder());
        }
        routeStageMapper.updateById(stage);
    }

    /** B28 阶段删除：阶段题目序列随删（04 逻辑外键清理）。 */
    @Transactional
    public void deleteStage(long stageId) {
        requireStage(stageId);
        routeStageItemMapper.delete(new LambdaQueryWrapper<RouteStageItem>()
                .eq(RouteStageItem::getStageId, stageId));
        routeStageMapper.deleteById(stageId);
    }

    // ==================== B29 阶段条目 ====================

    /** B29 批量追加（uk_stage_question 去重，返回实际新增数；题目必须存在 B3101）。 */
    @Transactional
    public AddedVO addStageItems(long stageId, QuestionIdsReq req) {
        requireStage(stageId);
        Set<Long> existing = routeStageItemMapper.selectList(new LambdaQueryWrapper<RouteStageItem>()
                        .eq(RouteStageItem::getStageId, stageId)).stream()
                .map(RouteStageItem::getQuestionId).collect(Collectors.toSet());
        int maxSort = routeStageItemMapper.selectList(new LambdaQueryWrapper<RouteStageItem>()
                        .eq(RouteStageItem::getStageId, stageId)).stream()
                .mapToInt(i -> i.getSortOrder() == null ? 0 : i.getSortOrder()).max().orElse(0);
        int added = 0;
        int sortOrder = maxSort;
        Set<Long> seen = new HashSet<>();
        for (Long questionId : new LinkedHashSet<>(req.questionIds())) {
            if (questionId == null || !seen.add(questionId)) {
                continue;
            }
            if (questionMapper.selectById(questionId) == null) {
                throw new BizException(ErrorCode.B3101);
            }
            if (!existing.add(questionId)) {
                continue;
            }
            RouteStageItem item = new RouteStageItem();
            item.setStageId(stageId);
            item.setQuestionId(questionId);
            item.setSortOrder(++sortOrder);
            routeStageItemMapper.insert(item);
            added++;
        }
        return new AddedVO(added);
    }

    @Transactional
    public void deleteStageItem(long itemId) {
        RouteStageItem item = routeStageItemMapper.selectById(itemId);
        if (item == null) {
            throw new BizException(ErrorCode.B3103);
        }
        routeStageItemMapper.deleteById(itemId);
    }

    // ==================== B30 题单管理 ====================

    @Transactional
    public Long createCollection(CollectionSaveReq req) {
        taxonomyService.requirePositionById(req.positionId());
        QuestionCollection collection = new QuestionCollection();
        collection.setPositionId(req.positionId());
        applyCollection(collection, req);
        collection.setType("official");   // 首版唯一类型（04 collection 注释）
        collection.setStatus(1);
        insertSafely(() -> collectionMapper.insert(collection));
        return collection.getId();
    }

    @Transactional
    public void updateCollection(long id, CollectionSaveReq req) {
        QuestionCollection collection = requireCollection(id);
        applyCollection(collection, req);
        updateSafely(() -> collectionMapper.updateById(collection));
    }

    @Transactional
    public void updateCollectionStatus(long id, int status) {
        QuestionCollection collection = requireCollection(id);
        collection.setStatus(status);
        collectionMapper.updateById(collection);
    }

    /** B30 题单批量追加（uk_collection_question 去重；题目必须存在 B3101）。 */
    @Transactional
    public AddedVO addCollectionItems(long collectionId, QuestionIdsReq req) {
        requireCollection(collectionId);
        Set<Long> existing = collectionItemMapper.selectList(new LambdaQueryWrapper<CollectionItem>()
                        .eq(CollectionItem::getCollectionId, collectionId)).stream()
                .map(CollectionItem::getQuestionId).collect(Collectors.toSet());
        int maxSort = collectionItemMapper.selectList(new LambdaQueryWrapper<CollectionItem>()
                        .eq(CollectionItem::getCollectionId, collectionId)).stream()
                .mapToInt(i -> i.getSortOrder() == null ? 0 : i.getSortOrder()).max().orElse(0);
        int added = 0;
        int sortOrder = maxSort;
        Set<Long> seen = new HashSet<>();
        for (Long questionId : new LinkedHashSet<>(req.questionIds())) {
            if (questionId == null || !seen.add(questionId)) {
                continue;
            }
            if (questionMapper.selectById(questionId) == null) {
                throw new BizException(ErrorCode.B3101);
            }
            if (!existing.add(questionId)) {
                continue;
            }
            CollectionItem item = new CollectionItem();
            item.setCollectionId(collectionId);
            item.setQuestionId(questionId);
            item.setSortOrder(++sortOrder);
            collectionItemMapper.insert(item);
            added++;
        }
        return new AddedVO(added);
    }

    @Transactional
    public void deleteCollectionItem(long itemId) {
        CollectionItem item = collectionItemMapper.selectById(itemId);
        if (item == null) {
            throw new BizException(ErrorCode.B3103);
        }
        collectionItemMapper.deleteById(itemId);
    }

    // ==================== 内部 ====================

    private void applyCollection(QuestionCollection collection, CollectionSaveReq req) {
        collection.setName(req.name());
        collection.setSlug(req.slug());
        collection.setDescription(req.description());
        if (req.sortOrder() != null) {
            collection.setSortOrder(req.sortOrder());
        }
    }

    private Route requireRoute(long id) {
        Route route = routeMapper.selectById(id);
        if (route == null) {
            throw new BizException(ErrorCode.B3103);
        }
        return route;
    }

    private RouteStage requireStage(long id) {
        RouteStage stage = routeStageMapper.selectById(id);
        if (stage == null) {
            throw new BizException(ErrorCode.B3103);
        }
        return stage;
    }

    private QuestionCollection requireCollection(long id) {
        QuestionCollection collection = collectionMapper.selectById(id);
        if (collection == null) {
            throw new BizException(ErrorCode.B3103);
        }
        return collection;
    }

    private List<Long> stageIdsOf(long routeId) {
        return routeStageMapper.selectList(new LambdaQueryWrapper<RouteStage>()
                        .eq(RouteStage::getRouteId, routeId)).stream()
                .map(RouteStage::getId).toList();
    }

    /** 保持序列顺序装配上架题（下架题静默隐藏——用户面渲染口径）。 */
    private List<QuestionBriefVO> assembleLive(List<Long> questionIds) {
        if (questionIds.isEmpty()) {
            return List.of();
        }
        List<Question> batch = questionMapper.selectBatchIds(questionIds);
        if (batch == null || batch.isEmpty()) {
            return List.of();
        }
        Map<Long, Question> byId = batch.stream()
                .filter(q -> q.getStatus() != null && q.getStatus() == 1)
                .collect(Collectors.toMap(Question::getId, q -> q));
        return briefAssembler.assemble(questionIds.stream().map(byId::get)
                .filter(java.util.Objects::nonNull).toList());
    }

    private void insertSafely(Supplier<Integer> insert) {
        try {
            insert.get();
        } catch (DuplicateKeyException e) {
            throw new BizException(ErrorCode.B4105);
        }
    }

    private void updateSafely(Supplier<Integer> update) {
        try {
            update.get();
        } catch (DuplicateKeyException e) {
            throw new BizException(ErrorCode.B4105);
        }
    }
}
