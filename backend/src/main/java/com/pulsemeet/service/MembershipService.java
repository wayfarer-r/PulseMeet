package com.pulsemeet.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.pulsemeet.common.BusinessException;
import com.pulsemeet.common.ErrorCode;
import com.pulsemeet.common.MembershipPlanEnum;
import com.pulsemeet.entity.MemberRechargeLog;
import com.pulsemeet.entity.SysUser;
import com.pulsemeet.mapper.MemberRechargeLogMapper;
import com.pulsemeet.mapper.SysUserMapper;
import com.pulsemeet.service.strategy.MembershipValidityCalculator;
import com.pulsemeet.service.strategy.MembershipValidityStrategy;
import com.pulsemeet.vo.MembershipPlanVO;
import com.pulsemeet.vo.RechargeLogVO;
import com.pulsemeet.vo.RechargeResultVO;
import com.pulsemeet.vo.UserProfileVO;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.Arrays;
import java.util.List;

/**
 * 会员套餐展示、模拟支付充值与充值流水查询服务
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class MembershipService {

    private static final DateTimeFormatter ORDER_DATE_FORMAT = DateTimeFormatter.ofPattern("yyyyMMdd");

    private final SysUserMapper sysUserMapper;
    private final MemberRechargeLogMapper rechargeLogMapper;
    private final MembershipValidityCalculator validityCalculator;
    private final AuthService authService;

    public List<MembershipPlanVO> listPlans() {
        return Arrays.stream(MembershipPlanEnum.values())
                .map(plan -> MembershipPlanVO.builder()
                        .code(plan.getCode())
                        .name(plan.getName())
                        .days(plan.getDays())
                        .amount(plan.getAmount())
                        .description(plan.getDescription())
                        .recommended(plan.isRecommended())
                        .features(plan.getFeatures())
                        .build())
                .toList();
    }

    @Transactional(rollbackFor = Exception.class)
    public RechargeResultVO recharge(Long userId, String planCode) {
        return rechargeAt(userId, planCode, LocalDateTime.now());
    }

    /**
     * 支持注入基准时间的内部充值核心方法，便于精准单元测试与时间边界验证
     */
    @Transactional(rollbackFor = Exception.class)
    public RechargeResultVO rechargeAt(Long userId, String planCode, LocalDateTime now) {
        MembershipPlanEnum plan = MembershipPlanEnum.fromCode(planCode)
                .orElseThrow(() -> new BusinessException(ErrorCode.PLAN_NOT_FOUND));

        SysUser user = sysUserMapper.selectByIdForUpdate(userId);
        if (user == null) {
            throw new BusinessException(ErrorCode.USER_NOT_FOUND);
        }
        LocalDateTime beforeEndTime = user.getMemberEndTime();

        MembershipValidityStrategy.ValidityPeriod nextPeriod = validityCalculator.calculateNextPeriod(
                user.getMemberStartTime(),
                beforeEndTime,
                now,
                plan.getDays()
        );

        user.setUserType(1);
        user.setMemberStartTime(nextPeriod.startTime());
        user.setMemberEndTime(nextPeriod.endTime());
        sysUserMapper.updateById(user);

        MemberRechargeLog logEntity = new MemberRechargeLog();
        logEntity.setUserId(userId);
        logEntity.setPlanCode(plan.getCode());
        logEntity.setPlanName(plan.getName());
        logEntity.setAddDays(plan.getDays());
        logEntity.setAmount(plan.getAmount());
        logEntity.setBeforeEndTime(beforeEndTime);
        logEntity.setAfterEndTime(nextPeriod.endTime());
        logEntity.setCreateTime(now);
        rechargeLogMapper.insert(logEntity);

        log.info("会员模拟充值成功: userId={}, plan={}, +{}天, 新到期时间={}",
                userId, plan.getCode(), plan.getDays(), nextPeriod.endTime());

        UserProfileVO refreshedProfile = authService.buildUserProfile(user, now);
        return RechargeResultVO.builder()
                .log(toLogVO(logEntity))
                .user(refreshedProfile)
                .build();
    }

    public List<RechargeLogVO> listUserRechargeLogs(Long userId) {
        List<MemberRechargeLog> logs = rechargeLogMapper.selectList(
                new LambdaQueryWrapper<MemberRechargeLog>()
                        .eq(MemberRechargeLog::getUserId, userId)
                        .orderByDesc(MemberRechargeLog::getCreateTime)
                        .orderByDesc(MemberRechargeLog::getId)
                        .last("LIMIT 50")
        );
        return logs.stream().map(this::toLogVO).toList();
    }

    private RechargeLogVO toLogVO(MemberRechargeLog entity) {
        String datePart = entity.getCreateTime() != null
                ? entity.getCreateTime().format(ORDER_DATE_FORMAT)
                : LocalDateTime.now().format(ORDER_DATE_FORMAT);
        String orderNo = String.format("#PM-%s-%04d", datePart, entity.getId() != null ? entity.getId() : 0);

        return RechargeLogVO.builder()
                .id(entity.getId())
                .orderNo(orderNo)
                .planCode(entity.getPlanCode())
                .planName(entity.getPlanName())
                .addDays(entity.getAddDays())
                .amount(entity.getAmount())
                .beforeEndTime(entity.getBeforeEndTime())
                .afterEndTime(entity.getAfterEndTime())
                .createTime(entity.getCreateTime())
                .build();
    }
}
