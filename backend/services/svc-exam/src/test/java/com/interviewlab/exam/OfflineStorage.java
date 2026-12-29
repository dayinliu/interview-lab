package com.interviewlab.exam;

public abstract class OfflineStorage {
    // M4 起上下文含业务 Bean（Service/Mapper）：离线切片以 @MockBean 桩掉存储边界
    // （与 svc-bank/svc-user 离线切片同款，业务行为归 L2；Redis 缺席时 StartLockManager
    // 经 ObjectProvider 降级为仅 DB 检查，无需桩）
    @org.springframework.boot.test.mock.mockito.MockBean
    private com.interviewlab.exam.mapper.ExamPaperMapper examPaperMapper;
    @org.springframework.boot.test.mock.mockito.MockBean
    private com.interviewlab.exam.mapper.PaperQuestionMapper paperQuestionMapper;
    @org.springframework.boot.test.mock.mockito.MockBean
    private com.interviewlab.exam.mapper.ExamAttemptMapper examAttemptMapper;
    @org.springframework.boot.test.mock.mockito.MockBean
    private com.interviewlab.exam.mapper.AttemptAnswerMapper attemptAnswerMapper;
}
