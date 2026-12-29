package com.interviewlab.bank.dto;

import java.util.List;

/**
 * B3 知识点树节点（05 §5.4.2：{id,slug,name,level,questionCount,targetCount,children[]}）。
 * level 由 parent_id 推导：根=1、二级=2（04 knowledge_node 无 level 列）。
 */
public record KnowledgeNodeVO(Long id, String slug, String name, int level,
                              long questionCount, int targetCount, List<KnowledgeNodeVO> children) {
}
