package com.interviewlab.bank.config;

import com.baomidou.mybatisplus.annotation.DbType;
import com.baomidou.mybatisplus.extension.plugins.MybatisPlusInterceptor;
import com.baomidou.mybatisplus.extension.plugins.inner.PaginationInnerInterceptor;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * MyBatis-Plus 装配（03 §1：SQL 在 Mapper，分页插件供管理端 B12/B19/B21 列表）。
 *
 * <p>Mapper 注册不使用 @MapperScan：离线切片上下文（application-test.yml）排除
 * MybatisPlusAutoConfiguration 后无 SqlSessionFactory，@MapperScan 会以缺工厂的
 * MapperFactoryBean 阻断上下文；改为 mapper 接口逐个标注 @Mapper，由
 * MybatisPlusAutoConfiguration 的 AutoConfiguredMapperScannerRegistrar 扫描注册，
 * 离线切片自然跳过（与 svc-user MybatisPlusConfig 的差异在 M2 记录于类注释）。</p>
 */
@Configuration
public class MybatisPlusConfig {

    /** 分页 size 硬上限（03 §3.1 PageReq size ≤100；与 svc-user 同款深分页护栏）。 */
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
