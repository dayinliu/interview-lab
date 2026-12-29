package com.interviewlab.user.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.interviewlab.api.contract.dto.UserRefDTO;
import com.interviewlab.api.contract.dto.UserStatsSummaryDTO;
import com.interviewlab.api.contract.dto.UserTrendDTO;
import com.interviewlab.common.web.BizException;
import com.interviewlab.common.web.ErrorCode;
import com.interviewlab.user.entity.SysUser;
import com.interviewlab.user.mapper.SysUserMapper;
import org.springframework.stereotype.Service;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * svc-user internal 服务（05 §5.4.1 A16~A18，仅 compose 内网可达：
 * gateway 不路由 /internal + InternalAccessFilter 双保险，02 §3.2/§6）。
 */
@Service
public class UserInternalService {

    /** A16 批量查询上限（防内部误用全表拉取）。 */
    public static final int MAX_BATCH_IDS = 500;

    /** A18 趋势天数上限（05 契约 days≤90）。 */
    public static final int MAX_TREND_DAYS = 90;

    private static final DateTimeFormatter DATE_FORMAT = DateTimeFormatter.ofPattern("yyyy-MM-dd");

    private final SysUserMapper sysUserMapper;

    public UserInternalService(SysUserMapper sysUserMapper) {
        this.sysUserMapper = sysUserMapper;
    }

    /**
     * A16 批量查用户：ids 逗号分隔，按入参顺序返回已存在的用户快照
     * （缺失 id 跳过——跨库逻辑外键「显示已注销」由消费方处理，04 §4）。
     */
    public List<UserRefDTO> batchUsers(String ids) {
        List<Long> idList = parseIds(ids);
        if (idList.isEmpty()) {
            return List.of();
        }
        Map<Long, SysUser> byId = sysUserMapper.selectBatchIds(idList).stream()
                .collect(Collectors.toMap(SysUser::getId, Function.identity()));
        List<UserRefDTO> result = new ArrayList<>(idList.size());
        for (Long id : idList) {
            SysUser user = byId.get(id);
            if (user != null) {
                result.add(new UserRefDTO(user.getId(), user.getUsername(), user.getNickname(),
                        user.getRole(), user.getStatus()));
            }
        }
        return result;
    }

    /** A17 统计汇总（svc-admin O1 六卡数据源）：总数/今日新增/禁用数。 */
    public UserStatsSummaryDTO statsSummary() {
        long total = sysUserMapper.selectCount(null);
        LocalDateTime todayStart = LocalDate.now().atStartOfDay();
        long newToday = sysUserMapper.selectCount(
                new LambdaQueryWrapper<SysUser>().ge(SysUser::getCreatedAt, todayStart));
        long disabled = sysUserMapper.selectCount(
                new LambdaQueryWrapper<SysUser>().eq(SysUser::getStatus, 0));
        return new UserStatsSummaryDTO(total, newToday, disabled);
    }

    /** A18 新增用户趋势（含 0 填充的连续日期序列，svc-admin O2 图表直用）。 */
    public List<UserTrendDTO> statsTrend(Integer days) {
        if (days == null || days < 1 || days > MAX_TREND_DAYS) {
            throw new BizException(ErrorCode.G0101);
        }
        LocalDate today = LocalDate.now();
        LocalDate start = today.minusDays(days - 1L);
        QueryWrapper<SysUser> wrapper = new QueryWrapper<>();
        wrapper.select("DATE(created_at) AS stat_date", "COUNT(*) AS cnt")
                .ge("created_at", start.atStartOfDay())
                .groupBy("stat_date");
        Map<String, Long> counts = sysUserMapper.selectMaps(wrapper).stream()
                .collect(Collectors.toMap(
                        row -> String.valueOf(row.get("stat_date")),
                        row -> ((Number) row.get("cnt")).longValue()));
        List<UserTrendDTO> trend = new ArrayList<>(days);
        for (int i = 0; i < days; i++) {
            String date = DATE_FORMAT.format(start.plusDays(i));
            trend.add(new UserTrendDTO(date, counts.getOrDefault(date, 0L)));
        }
        return trend;
    }

    private static List<Long> parseIds(String ids) {
        if (ids == null || ids.isBlank()) {
            throw new BizException(ErrorCode.G0101);
        }
        List<Long> result = new ArrayList<>();
        for (String part : ids.split(",")) {
            String token = part.trim();
            if (token.isEmpty()) {
                continue;
            }
            try {
                long id = Long.parseLong(token);
                if (id <= 0) {
                    throw new NumberFormatException();
                }
                result.add(id);
            } catch (NumberFormatException e) {
                throw new BizException(ErrorCode.G0101);
            }
            if (result.size() > MAX_BATCH_IDS) {
                throw new BizException(ErrorCode.G0101);
            }
        }
        return result;
    }
}
