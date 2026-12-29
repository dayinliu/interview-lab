package com.interviewlab.bank;

public abstract class OfflineStorage {
    // M2 起上下文含业务 Bean（Service/Mapper）：离线切片以 @MockBean 桩掉存储边界
    // （与 svc-user 离线切片同款，业务行为归 L2）
    @org.springframework.boot.test.mock.mockito.MockBean private com.interviewlab.bank.mapper.PositionMapper positionMapper;
    @org.springframework.boot.test.mock.mockito.MockBean private com.interviewlab.bank.mapper.CategoryMapper categoryMapper;
    @org.springframework.boot.test.mock.mockito.MockBean private com.interviewlab.bank.mapper.KnowledgeNodeMapper knowledgeNodeMapper;
    @org.springframework.boot.test.mock.mockito.MockBean private com.interviewlab.bank.mapper.QuestionMapper questionMapper;
    @org.springframework.boot.test.mock.mockito.MockBean private com.interviewlab.bank.mapper.TagMapper tagMapper;
    @org.springframework.boot.test.mock.mockito.MockBean private com.interviewlab.bank.mapper.QuestionTagMapper questionTagMapper;
    @org.springframework.boot.test.mock.mockito.MockBean private com.interviewlab.bank.mapper.ImportBatchMapper importBatchMapper;
    @org.springframework.boot.test.mock.mockito.MockBean private com.interviewlab.bank.mapper.QcIssueMapper qcIssueMapper;
    @org.springframework.boot.test.mock.mockito.MockBean private com.interviewlab.bank.mapper.RouteMapper routeMapper;
    @org.springframework.boot.test.mock.mockito.MockBean private com.interviewlab.bank.mapper.RouteStageMapper routeStageMapper;
    @org.springframework.boot.test.mock.mockito.MockBean private com.interviewlab.bank.mapper.RouteStageItemMapper routeStageItemMapper;
    @org.springframework.boot.test.mock.mockito.MockBean private com.interviewlab.bank.mapper.QuestionCollectionMapper collectionMapper;
    @org.springframework.boot.test.mock.mockito.MockBean private com.interviewlab.bank.mapper.CollectionItemMapper collectionItemMapper;
    @org.springframework.boot.test.mock.mockito.MockBean protected org.springframework.data.redis.core.StringRedisTemplate stringRedisTemplate;
}
