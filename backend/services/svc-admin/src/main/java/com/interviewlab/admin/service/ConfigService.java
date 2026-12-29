package com.interviewlab.admin.service;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.fasterxml.jackson.annotation.JsonFormat;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.interviewlab.admin.entity.SysConfig;
import com.interviewlab.admin.mapper.SysConfigMapper;
import com.interviewlab.api.contract.dto.AuditLogDTO;
import com.interviewlab.common.security.UserPrincipal;
import com.interviewlab.common.web.BizException;
import com.interviewlab.common.web.ErrorCode;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 系统配置服务（05 O5/O6，04 §3.6 sys_config）。
 *
 * <p>O6 采用 PUT upsert 语义：键存在即更新（记录 updatedBy），不存在即创建
 * （幂等写入，与 REST PUT 语义一致）；O4101（配置键已存在）为契约注册的
 * 「新增冲突」码，供未来 POST /configs 建键路径预留（当前契约无该端点，
 * upsert 下恒不可达——见实现报告说明，rev-style A2 已登记）。value 长度上限 500
 * （列宽），key ≤100；校验失败 G0101（校验失败不写审计——审计覆盖<b>成功</b>配置写）。</p>
 *
 * <p><b>O6 同事务审计（rev-arch F1/rev-sec S1 修复，M6 门禁「管理写 100% 落审计」）</b>：
 * svc-admin 即审计归口服务，自身管理写不走 O7 Feign 自调——配置写与
 * {@code CONFIG_UPDATE} 审计行在<b>同一事务</b>内本地直插 audit_log：审计落库
 * 失败随配置写一并回滚（不留无审计的配置变更）；detail 记 actorId/actorName/key/
 * updatedBy/update-or-create/valueLength（value 本身不入 detail，避免键值敏感面扩大）。
 * 审计行组装与 O7 归口同构（actor 列提取复用 {@link AuditService#toRow}）。</p>
 */
@Service
public class ConfigService {

    private static final Logger log = LoggerFactory.getLogger(ConfigService.class);

    static final int KEY_MAX_LENGTH = 100;
    static final int VALUE_MAX_LENGTH = 500;

    /** 动作码（04 §3.6 审计动作清单注册：CONFIG_UPDATE）。 */
    public static final String ACTION_CONFIG_UPDATE = "CONFIG_UPDATE";

    private final SysConfigMapper configMapper;
    private final AuditService auditService;
    private final ObjectMapper objectMapper = new ObjectMapper();

    public ConfigService(SysConfigMapper configMapper, AuditService auditService) {
        this.configMapper = configMapper;
        this.auditService = auditService;
    }

    /** 配置 VO（与 05 O5 出参一致）。 */
    public record ConfigVO(String configKey, String configValue, String description,
                           @JsonFormat(pattern = "yyyy-MM-dd HH:mm:ss") LocalDateTime updatedAt) {
    }

    /** O5 全量列表（按 config_key 升序）。 */
    public List<ConfigVO> list() {
        return configMapper.selectList(new QueryWrapper<SysConfig>().orderByAsc("config_key"))
                .stream()
                .map(row -> new ConfigVO(row.getConfigKey(), row.getConfigValue(),
                        row.getDescription(), row.getUpdatedAt()))
                .toList();
    }

    /**
     * O6 upsert：键存在更新（含 updatedBy），不存在创建；重复键竞态以更新兜底。
     * 成功写与 {@link #ACTION_CONFIG_UPDATE} 审计同事务落库（失败一起回滚）。
     *
     * @param actor 操作人（AdminGuard 已校验 ADMIN；恒非 null）
     */
    @Transactional
    public void put(String key, String value, UserPrincipal actor) {
        if (key == null || key.isBlank() || key.length() > KEY_MAX_LENGTH) {
            throw new BizException(ErrorCode.G0101,
                    "config key 不能为空且 ≤" + KEY_MAX_LENGTH + " 字符");
        }
        if (value == null || value.length() > VALUE_MAX_LENGTH) {
            throw new BizException(ErrorCode.G0101,
                    "config value 不能为空且 ≤" + VALUE_MAX_LENGTH + " 字符");
        }
        String mode;
        SysConfig existing = configMapper.selectOne(new QueryWrapper<SysConfig>()
                .eq("config_key", key));
        if (existing != null) {
            existing.setConfigValue(value);
            existing.setUpdatedBy(actor != null ? actor.userId() : null);
            configMapper.updateById(existing);
            mode = "update";
            log.info("[Config] 配置更新 key={} updatedBy={}", key,
                    actor != null ? actor.userId() : null);
        } else {
            SysConfig row = new SysConfig();
            row.setConfigKey(key);
            row.setConfigValue(value);
            row.setUpdatedBy(actor != null ? actor.userId() : null);
            try {
                configMapper.insert(row);
                mode = "create";
                log.info("[Config] 配置新增 key={} updatedBy={}", key,
                        actor != null ? actor.userId() : null);
            } catch (DuplicateKeyException e) {
                // 并发建键竞态：转为更新
                existing = configMapper.selectOne(new QueryWrapper<SysConfig>().eq("config_key", key));
                existing.setConfigValue(value);
                existing.setUpdatedBy(actor != null ? actor.userId() : null);
                configMapper.updateById(existing);
                mode = "update";
            }
        }
        auditPut(key, actor, mode, value.length());
    }

    /** 同事务审计行（本地直插 audit_log，svc-admin 即归口，不走 O7 自调）。 */
    private void auditPut(String key, UserPrincipal actor, String mode, int valueLength) {
        Map<String, Object> detail = new LinkedHashMap<>();
        if (actor != null) {
            detail.put("actorId", actor.userId());
            detail.put("actorName", actor.username());
        }
        detail.put("key", key);
        detail.put("updatedBy", actor != null ? actor.userId() : null);
        detail.put("mode", mode);
        detail.put("valueLength", valueLength);
        auditService.ingestSync(new AuditLogDTO("svc-admin", ACTION_CONFIG_UPDATE, "sys_config",
                key, toJson(detail), null));
    }

    private String toJson(Map<String, Object> detail) {
        try {
            return objectMapper.writeValueAsString(detail);
        } catch (Exception e) {
            return "{}";
        }
    }
}
