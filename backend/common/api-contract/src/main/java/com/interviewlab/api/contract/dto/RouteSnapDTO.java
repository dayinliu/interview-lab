package com.interviewlab.api.contract.dto;

import java.util.List;

public record RouteSnapDTO(Long id, String name, List<Stage> stages) {
    public record Stage(Long id, String name, List<Long> questionIds) {}
}
