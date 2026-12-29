package com.interviewlab.admin.config;

import com.baomidou.mybatisplus.annotation.DbType;
import com.baomidou.mybatisplus.extension.plugins.MybatisPlusInterceptor;
import com.baomidou.mybatisplus.extension.plugins.inner.PaginationInnerInterceptor;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * MyBatis-Plus 装配（03 §1：SQL 在 Mapper，分页插件供 O4 审计检索）。
 *
 * <p>Mapper 注册不使用 @MapperScan：离线切片上下文（application-test.yml）排除
 * MybatisPlusAutoConfiguration 后无 SqlSessionFactory，@MapperScan 会以缺工厂的
 * MapperFactoryBean 阻断上下文；改为 mapper 接口逐个标注 @Mapper（与
 * svc-user/svc-bank/svc-ai 同款）。</p>
 */
@Configuration
public class MybatisPlusConfig {

    /** 分页 size 硬上限（03 §3.1 PageReq size ≤100；数据层兜底护栏）。 */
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
