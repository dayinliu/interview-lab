package com.interviewlab.ai.integration;

/**
 * 上游对话消息（OpenAI /chat/completions messages 形制）：
 * role ∈ system/user/assistant，PromptBuilder（ChatService/InterviewService）负责装配。
 */
public record PromptMessage(String role, String content) {

    public static PromptMessage system(String content) {
        return new PromptMessage("system", content);
    }

    public static PromptMessage user(String content) {
        return new PromptMessage("user", content);
    }

    public static PromptMessage assistant(String content) {
        return new PromptMessage("assistant", content);
    }
}
