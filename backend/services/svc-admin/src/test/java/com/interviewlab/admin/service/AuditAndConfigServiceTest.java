package com.interviewlab.admin.service;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.interviewlab.admin.entity.AuditLog;
import com.interviewlab.admin.entity.SysConfig;
import com.interviewlab.admin.mapper.AuditLogMapper;
import com.interviewlab.admin.mapper.SysConfigMapper;
import com.interviewlab.api.contract.dto.AuditLogDTO;
import com.interviewlab.common.web.BizException;
import com.interviewlab.common.web.ErrorCode;
import com.interviewlab.common.web.PageReq;
import com.interviewlab.common.web.PageVO;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.dao.DuplicateKeyException;

import java.util.List;
import java.util.concurrent.Executor;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 审计归口与配置 L1：O7 DTO→行提取（actor 列/非法 JSON 包裹）、必填校验 G0101、
 * 异步入库失败不重试不抛出、O4 分页过滤传参、IMPORT_FAILED 口径（errors>0 且
 * 非演练）；O6 upsert 与并发建键竞态兜底、长度校验 G0101。
 */
class AuditAndConfigServiceTest {

    private AuditLogMapper auditMapper;
    private AuditService auditService;
    private SysConfigMapper configMapper;
    private ConfigService configService;

    /** 直跑 executor（异步归口在测试中同步执行）。 */
    private static final Executor DIRECT = Runnable::run;

    @BeforeEach
    void setUp() {
        auditMapper = mock(AuditLogMapper.class);
        auditService = new AuditService(auditMapper, DIRECT);
        configMapper = mock(SysConfigMapper.class);
        configService = new ConfigService(configMapper, auditService);
    }

    // ---- O7 toRow ----

    @Test
    void to_row_should_extract_actor_columns_and_keep_detail() {
        AuditLogDTO entry = new AuditLogDTO("svc-bank", "IMPORT_RUN", "import_batch", "3",
                "{\"actorId\":9,\"actorName\":\"admin\",\"inserted\":10,\"errors\":0}",
                "127.0.0.1");
        AuditLog row = auditService.toRow(entry);
        assertThat(row.getService()).isEqualTo("svc-bank");
        assertThat(row.getAction()).isEqualTo("IMPORT_RUN");
        assertThat(row.getActorId()).isEqualTo(9L);
        assertThat(row.getActorName()).isEqualTo("admin");
        assertThat(row.getDetail()).contains("inserted");
        assertThat(row.getIp()).isEqualTo("127.0.0.1");
    }

    @Test
    void to_row_should_wrap_invalid_json_and_tolerate_nulls() {
        AuditLogDTO entry = new AuditLogDTO("svc-user", "USER_DISABLE", "user", "5",
                "不是JSON文本", null);
        AuditLog row = auditService.toRow(entry);
        assertThat(row.getActorId()).isNull();
        assertThat(row.getDetail()).isEqualTo("{\"raw\":\"不是JSON文本\"}");

        AuditLog empty = auditService.toRow(
                new AuditLogDTO("svc-user", "USER_DISABLE", "user", "5", null, null));
        assertThat(empty.getDetail()).isEqualTo("{}");
    }

    @Test
    void ingest_should_validate_required_fields_with_g0101() {
        assertThatThrownBy(() -> auditService.ingestAsync(
                new AuditLogDTO("", "ACTION", null, null, null, null)))
                .isInstanceOfSatisfying(BizException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.G0101));
        assertThatThrownBy(() -> auditService.ingestAsync(null))
                .isInstanceOf(BizException.class);
        verify(auditMapper, never()).insert(any(AuditLog.class));
    }

    @Test
    void ingest_should_swallow_db_failure_without_retry() {
        doThrow(new DuplicateKeyException("pk")).when(auditMapper).insert(any(AuditLog.class));
        // 不抛出（O7：失败仅 WARN 不重试）
        auditService.ingestAsync(new AuditLogDTO("svc-bank", "QC_HANDLE", "qc_issue", "1",
                "{\"actorId\":9}", null));
        verify(auditMapper).insert(any(AuditLog.class));
    }

    // ---- O4 ----

    @Test
    @SuppressWarnings("unchecked")
    void page_should_delegate_to_mapper_with_pagination() {
        com.baomidou.mybatisplus.extension.plugins.pagination.Page<AuditLog> page =
                new com.baomidou.mybatisplus.extension.plugins.pagination.Page<>(1, 20, 1);
        AuditLog row = new AuditLog();
        row.setId(1L);
        row.setActorName("admin");
        row.setService("svc-bank");
        row.setAction("IMPORT_RUN");
        row.setDetail("{}");
        page.setRecords(List.of(row));
        when(auditMapper.selectPage(any(), any())).thenReturn(page);

        PageVO<AuditService.AuditLogVO> vo =
                auditService.page(new PageReq(1, 20), "IMPORT_RUN", 9L);
        assertThat(vo.getTotal()).isEqualTo(1);
        assertThat(vo.getList().get(0).actorName()).isEqualTo("admin");
        assertThat(vo.getList().get(0).action()).isEqualTo("IMPORT_RUN");
    }

    // ---- IMPORT_FAILED 口径 ----

    @Test
    void count_import_failed_should_count_real_failures_only() {
        when(auditMapper.selectList(any(QueryWrapper.class))).thenReturn(List.of(
                auditRow("{\"errors\":2,\"dryRun\":false}"),      // 计入
                auditRow("{\"errors\":0,\"dryRun\":false}"),      // 不计入（无错）
                auditRow("{\"errors\":5,\"dryRun\":true}"),       // 不计入（演练）
                auditRow("broken"),                                // 解析失败不计入
                auditRow(null)));                                  // 空 detail 不计入
        assertThat(auditService.countImportFailed()).isEqualTo(1);
    }

    // ---- O5/O6 ----

    @Test
    void put_should_update_existing_key_with_actor() {
        SysConfig existing = new SysConfig();
        existing.setId(1L);
        existing.setConfigKey("register.enabled");
        existing.setConfigValue("true");
        when(configMapper.selectOne(any())).thenReturn(existing);

        configService.put("register.enabled", "false", actor());

        ArgumentCaptor<SysConfig> captor = ArgumentCaptor.forClass(SysConfig.class);
        verify(configMapper).updateById(captor.capture());
        assertThat(captor.getValue().getConfigValue()).isEqualTo("false");
        assertThat(captor.getValue().getUpdatedBy()).isEqualTo(9L);
        verify(configMapper, never()).insert(any(SysConfig.class));

        // O6 同事务审计（rev-arch F1）：成功写必伴随 CONFIG_UPDATE 行（actor 列提取同构）
        ArgumentCaptor<AuditLog> auditCaptor = ArgumentCaptor.forClass(AuditLog.class);
        verify(auditMapper).insert(auditCaptor.capture());
        assertThat(auditCaptor.getValue().getAction()).isEqualTo("CONFIG_UPDATE");
        assertThat(auditCaptor.getValue().getService()).isEqualTo("svc-admin");
        assertThat(auditCaptor.getValue().getTargetType()).isEqualTo("sys_config");
        assertThat(auditCaptor.getValue().getTargetId()).isEqualTo("register.enabled");
        assertThat(auditCaptor.getValue().getActorId()).isEqualTo(9L);
        assertThat(auditCaptor.getValue().getActorName()).isEqualTo("admin");
        assertThat(auditCaptor.getValue().getDetail()).contains("\"mode\":\"update\"");
    }

    @Test
    void put_should_create_missing_key_with_create_mode_audit() {
        when(configMapper.selectOne(any())).thenReturn(null);

        configService.put("qc.highfreq.whitelist.java.collections", "题1,题2", actor());

        ArgumentCaptor<SysConfig> captor = ArgumentCaptor.forClass(SysConfig.class);
        verify(configMapper).insert(captor.capture());
        assertThat(captor.getValue().getConfigKey()).isEqualTo("qc.highfreq.whitelist.java.collections");

        ArgumentCaptor<AuditLog> auditCaptor = ArgumentCaptor.forClass(AuditLog.class);
        verify(auditMapper).insert(auditCaptor.capture());
        assertThat(auditCaptor.getValue().getAction()).isEqualTo("CONFIG_UPDATE");
        assertThat(auditCaptor.getValue().getDetail()).contains("\"mode\":\"create\"");
    }

    @Test
    void put_should_not_write_audit_on_validation_failure() {
        assertThatThrownBy(() -> configService.put(" ", "v", actor()))
                .isInstanceOf(BizException.class);
        verify(auditMapper, never()).insert(any(AuditLog.class));
        verify(configMapper, never()).updateById(any(SysConfig.class));
    }

    @Test
    void put_should_fall_back_to_update_on_insert_race() {
        when(configMapper.selectOne(any()))
                .thenReturn(null)
                .thenReturn(existingKey());
        doThrow(new DuplicateKeyException("uk_config_key")).when(configMapper).insert(any(SysConfig.class));

        configService.put("new.key", "v", actor());

        verify(configMapper).updateById(any(SysConfig.class));
        // 竞态兜底后的更新同样落审计
        verify(auditMapper).insert(org.mockito.ArgumentMatchers.argThat((AuditLog row) ->
                "CONFIG_UPDATE".equals(row.getAction())));
    }

    @Test
    void put_should_validate_key_and_value_bounds_with_g0101() {
        assertThatThrownBy(() -> configService.put(" ", "v", actor()))
                .isInstanceOfSatisfying(BizException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.G0101));
        assertThatThrownBy(() -> configService.put("k".repeat(101), "v", actor()))
                .isInstanceOf(BizException.class);
        assertThatThrownBy(() -> configService.put("k", null, actor()))
                .isInstanceOf(BizException.class);
        assertThatThrownBy(() -> configService.put("k", "v".repeat(501), actor()))
                .isInstanceOf(BizException.class);
    }

    private static com.interviewlab.common.security.UserPrincipal actor() {
        return new com.interviewlab.common.security.UserPrincipal(9L, "admin", "ADMIN");
    }

    @Test
    @SuppressWarnings("unchecked")
    void list_should_return_all_configs_ordered() {
        com.baomidou.mybatisplus.extension.plugins.pagination.Page<AuditLog> ignore = null;
        SysConfig row = new SysConfig();
        row.setConfigKey("ai.chat.daily-limit");
        row.setConfigValue("20");
        row.setDescription("AI 问答日配额");
        when(configMapper.selectList(any())).thenReturn(List.of(row));

        List<ConfigService.ConfigVO> configs = configService.list();
        assertThat(configs).hasSize(1);
        assertThat(configs.get(0).configKey()).isEqualTo("ai.chat.daily-limit");
    }

    private AuditLog auditRow(String detail) {
        AuditLog row = new AuditLog();
        row.setId(1L);
        row.setService("svc-bank");
        row.setAction("IMPORT_RUN");
        row.setDetail(detail);
        return row;
    }

    private SysConfig existingKey() {
        SysConfig config = new SysConfig();
        config.setId(2L);
        config.setConfigKey("new.key");
        config.setConfigValue("old");
        return config;
    }
}
