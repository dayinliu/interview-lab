package com.interviewlab.bank.controller;

import com.interviewlab.bank.dto.CollectionDetailVO;
import com.interviewlab.bank.dto.CollectionVO;
import com.interviewlab.bank.dto.KnowledgeNodeVO;
import com.interviewlab.bank.dto.PositionVO;
import com.interviewlab.bank.dto.QuestionBriefVO;
import com.interviewlab.bank.dto.QuestionDetailVO;
import com.interviewlab.bank.dto.RouteDetailVO;
import com.interviewlab.bank.dto.RouteVO;
import com.interviewlab.bank.dto.CategoryVO;
import com.interviewlab.bank.service.QuestionQueryService;
import com.interviewlab.bank.service.RouteCollectionService;
import com.interviewlab.bank.service.TaxonomyService;
import com.interviewlab.common.web.PageReq;
import com.interviewlab.common.web.PageVO;
import com.interviewlab.common.web.Result;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * 题库用户面（05 §5.4.2 B1~B11，前缀 /api/bank 经网关 StripPrefix=2 → 根路径）。
 *
 * <p>权限（05 §2 矩阵）：岗位/分类/知识点树/题目列表/搜索/路线题单浏览匿名；
 * 题目详情（B5）与随机抽题（B6）登录档——匿名访问详情 403 B2101 引导登录（游客白嫖防线），
 * 随机抽题匿名 401 G0201（服务端二次校验）。controller 只做参数校验与编排（03 §1）。</p>
 */
@RestController
@RequestMapping
public class BankQueryController {

    private final TaxonomyService taxonomyService;
    private final QuestionQueryService questionQueryService;
    private final RouteCollectionService routeCollectionService;

    public BankQueryController(TaxonomyService taxonomyService, QuestionQueryService questionQueryService,
                               RouteCollectionService routeCollectionService) {
        this.taxonomyService = taxonomyService;
        this.questionQueryService = questionQueryService;
        this.routeCollectionService = routeCollectionService;
    }

    /** B1 岗位列表（匿名）。 */
    @GetMapping("/positions")
    public Result<List<PositionVO>> positions() {
        return Result.ok(taxonomyService.listPositions());
    }

    /** B2 岗位下分类列表（匿名；position code 必填 B1101）。 */
    @GetMapping("/categories")
    public Result<List<CategoryVO>> categories(@RequestParam("position") String position) {
        return Result.ok(taxonomyService.listCategories(position));
    }

    /** B3 知识点树（匿名；position+category 必填）。 */
    @GetMapping("/knowledge/tree")
    public Result<List<KnowledgeNodeVO>> knowledgeTree(@RequestParam("position") String position,
                                                       @RequestParam("category") String category) {
        return Result.ok(taxonomyService.knowledgeTree(position, category));
    }

    /** B4 多维筛选题目列表（匿名；匿名/登录同构，无答案字段）。 */
    @GetMapping("/questions")
    public Result<PageVO<QuestionBriefVO>> questions(@Valid PageReq pageReq,
                                                     @RequestParam(required = false) String position,
                                                     @RequestParam(required = false) String category,
                                                     @RequestParam(required = false) String knowledge,
                                                     @RequestParam(required = false) String tag,
                                                     @RequestParam(name = "enterpriseTag", required = false) String enterpriseTag,
                                                     @RequestParam(required = false) Integer difficulty,
                                                     @RequestParam(required = false) Integer frequency,
                                                     @RequestParam(required = false) String sort) {
        return Result.ok(questionQueryService.page(pageReq, position, category, knowledge, tag,
                enterpriseTag, difficulty, frequency, sort));
    }

    /** B5 题目详情（登录档；匿名 403 B2101 / 不存在或下架 404 B3101）。 */
    @GetMapping("/questions/{id}")
    public Result<QuestionDetailVO> questionDetail(@PathVariable long id) {
        return Result.ok(questionQueryService.detail(id));
    }

    /** B6 随机抽题（登录档；count 默认 5）。 */
    @GetMapping("/questions/random")
    public Result<List<QuestionBriefVO>> random(@RequestParam(required = false) Integer count,
                                                @RequestParam(required = false) String position,
                                                @RequestParam(required = false) String category,
                                                @RequestParam(required = false) Integer difficulty) {
        return Result.ok(questionQueryService.random(count, position, category, difficulty));
    }

    /** B7 全文搜索（匿名；title+stem+quick_answer ngram 相关度排序）。 */
    @GetMapping("/search")
    public Result<PageVO<QuestionBriefVO>> search(@RequestParam("q") String q,
                                                  @RequestParam(required = false) String position,
                                                  @Valid PageReq pageReq) {
        return Result.ok(questionQueryService.search(q, position, pageReq));
    }

    /** B8 学习路线列表（匿名）。 */
    @GetMapping("/routes")
    public Result<List<RouteVO>> routes(@RequestParam("position") String position) {
        return Result.ok(routeCollectionService.listRoutes(position));
    }

    /** B9 路线详情（匿名；B3103 不存在）。 */
    @GetMapping("/routes/{slug}")
    public Result<RouteDetailVO> routeDetail(@PathVariable String slug) {
        return Result.ok(routeCollectionService.routeDetail(slug));
    }

    /** B10 专题题单列表（匿名）。 */
    @GetMapping("/collections")
    public Result<List<CollectionVO>> collections(@RequestParam("position") String position) {
        return Result.ok(routeCollectionService.listCollections(position));
    }

    /** B11 题单详情（匿名；B3103 不存在）。 */
    @GetMapping("/collections/{slug}")
    public Result<CollectionDetailVO> collectionDetail(@PathVariable String slug) {
        return Result.ok(routeCollectionService.collectionDetail(slug));
    }
}
