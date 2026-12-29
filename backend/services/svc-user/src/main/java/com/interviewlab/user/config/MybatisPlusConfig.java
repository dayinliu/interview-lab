package com.interviewlab.user.config;

import com.baomidou.mybatisplus.annotation.DbType;
import com.baomidou.mybatisplus.extension.plugins.MybatisPlusInterceptor;
import com.baomidou.mybatisplus.extension.plugins.inner.PaginationInnerInterceptor;
import org.mybatis.spring.annotation.MapperScan;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * MyBatis-Plus 装配（03 §1：SQL 在 Mapper，分页插件供管理端 A12 列表）。
 */
@Configuration
@MapperScan("com.interviewlab.user.mapper")
public class MybatisPlusConfig {

    /** 分页 size 硬上限（03 §3.1 PageReq size ≤100；rev-arch R1 F-ARCH-03 深分页护栏）。 */
    static final long PAGE_SIZE_HARD_LIMIT = 100L;

    @Bean
    public MybatisPlusInterceptor mybatisPlusInterceptor() {
        MybatisPlusInterceptor interceptor = new MybatisPlusInterceptor();
        PaginationInnerInterceptor pagination = new PaginationInnerInterceptor(DbType.MYSQL);
        // 参数校验（@Valid + @Max(100)）之外的数据层兜底：即使非法 size 漏过校验，
        // 分页插件也强制截断到 100，杜绝 size=-1（MP 会忽略 limit）触发的全表拉取
        pagination.setMaxLimit(PAGE_SIZE_HARD_LIMIT);
        interceptor.addInnerInterceptor(pagination);
        return interceptor;
    }
}
