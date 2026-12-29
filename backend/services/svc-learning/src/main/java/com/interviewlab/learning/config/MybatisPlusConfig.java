package com.interviewlab.learning.config;

import com.baomidou.mybatisplus.annotation.DbType;
import com.baomidou.mybatisplus.extension.plugins.MybatisPlusInterceptor;
import com.baomidou.mybatisplus.extension.plugins.inner.PaginationInnerInterceptor;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * MyBatis-Plus 装配（03 §1：SQL 在 Mapper，分页插件供 L1/L2/L5/L8/L11 列表）。
 * 与 svc-bank/svc-user 同款：不用 @MapperScan（离线切片免缺工厂阻断），mapper 逐个 @Mapper。
 */
@Configuration
public class MybatisPlusConfig {

    /** 分页 size 硬上限（03 §3.1 PageReq size ≤100；数据层兜底防全表拉取）。 */
    static final long PAGE_SIZE_HARD_LIMIT = 100L;

    @Bean
    public MybatisPlusInterceptor mybatisPlusInterceptor() {
        MybatisPlusInterceptor interceptor = new MybatisPlusInterceptor();
        PaginationInnerInterceptor pagination = new PaginationInnerInterceptor(DbType.MYSQL);
        pagination.setMaxLimit(PAGE_SIZE_HARD_LIMIT);
        interceptor.addInnerInterceptor(pagination);
        return interceptor;
    }
}
