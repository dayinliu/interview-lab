package com.interviewlab.exam.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;

import java.util.List;

/**
 * E10/E12 组卷请求（{@code {name,positionId,mode,config:{durationMin,items:[{categoryId?,difficulty?,count}]}}}）。
 * 创建即校验题源充足（不足 400 E1101 指明缺口，05 契约）；枚举/越界校验在服务层
 * （E1101 组卷配置不合法优先于通用 G0101）。
 */
public record PaperCreateReq(@NotBlank String name, @NotNull Long positionId, String mode,
                             PaperConfig config) {

    /** 组卷配置。 */
    public record PaperConfig(Integer durationMin, List<ConfigItem> items) {
    }

    /** 抽题条目（categoryId 可空 = 全分类；difficulty 可空 = 全难度）。 */
    public record ConfigItem(Long categoryId, Integer difficulty, Integer count) {
    }
}
