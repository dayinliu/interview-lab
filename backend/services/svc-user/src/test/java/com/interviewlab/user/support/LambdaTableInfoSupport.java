package com.interviewlab.user.support;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.interviewlab.user.entity.SysUser;
import com.interviewlab.user.entity.UserAvatar;
import org.apache.ibatis.builder.MapperBuilderAssistant;

/**
 * 纯 Mockito 单测的 MyBatis-Plus lambda 列名缓存初始化：
 * {@code LambdaUpdateWrapper.set} 在构造期即解析实体列名（{@code LambdaQueryWrapper.eq}
 * 为惰性渲染，单测无需缓存），需要 TableInfo 缓存；离线单测无 Mapper 扫描装配，
 * 显式注册被测实体（幂等：缓存命中直接返回）。
 * L2 全上下文 IT 不需要——真实 Mapper 装配时 TableInfo 已就绪。
 */
public final class LambdaTableInfoSupport {

    private static final MybatisConfiguration CONFIGURATION = new MybatisConfiguration();

    private LambdaTableInfoSupport() {
    }

    public static void initUserEntities() {
        MapperBuilderAssistant assistant = new MapperBuilderAssistant(CONFIGURATION, "");
        TableInfoHelper.initTableInfo(assistant, SysUser.class);
        TableInfoHelper.initTableInfo(assistant, UserAvatar.class);
    }
}
