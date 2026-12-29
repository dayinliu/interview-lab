package com.interviewlab.bank.internal;

import com.interviewlab.api.contract.dto.PositionSnapDTO;
import com.interviewlab.api.contract.dto.RouteSnapDTO;
import com.interviewlab.bank.dto.QuestionBriefVO;
import com.interviewlab.bank.service.QuestionQueryService;
import com.interviewlab.bank.service.RouteCollectionService;
import com.interviewlab.bank.service.TaxonomyService;
import com.interviewlab.common.web.PageReq;
import com.interviewlab.common.web.PageVO;
import com.interviewlab.common.web.Result;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/** 学习与考试使用的只读目录。题目可见性与 B4、B9 保持一致。 */
@RestController
@RequestMapping("/internal/bank")
public class BankDirectoryController {
    private final RouteCollectionService routes;
    private final TaxonomyService taxonomy;
    private final QuestionQueryService questions;

    public BankDirectoryController(RouteCollectionService routes, TaxonomyService taxonomy,
                                   QuestionQueryService questions) {
        this.routes = routes;
        this.taxonomy = taxonomy;
        this.questions = questions;
    }

    @GetMapping("/routes/batch")
    public Result<List<RouteSnapDTO>> routesBatch(@RequestParam("ids") String ids) {
        return Result.ok(routes.liveRoutes(ids).stream()
                .map(r -> new RouteSnapDTO(r.route().id(), r.route().name(), r.stages().stream()
                        .map(stage -> new RouteSnapDTO.Stage(stage.id(), stage.name(),
                                stage.items().stream().map(QuestionBriefVO::id).toList()))
                        .toList()))
                .toList());
    }

    @GetMapping("/positions")
    public Result<List<PositionSnapDTO>> positions() {
        return Result.ok(taxonomy.listPositions().stream()
                .map(p -> new PositionSnapDTO(p.id(), p.code(), p.status())).toList());
    }

    @GetMapping("/questions/briefs")
    public Result<PageVO<QuestionBriefVO>> questionBriefs(@Valid PageReq page,
            @RequestParam(value = "position", required = false) String position,
            @RequestParam(value = "category", required = false) String category) {
        return Result.ok(questions.page(page, position, category, null, null, null, null, null, null));
    }
}
