package com.pulsemeet.service;

import cn.dev33.satoken.stp.StpUtil;
import cn.hutool.crypto.digest.BCrypt;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.pulsemeet.common.BusinessException;
import com.pulsemeet.common.ErrorCode;
import com.pulsemeet.config.MeetingProperties;
import com.pulsemeet.dto.LoginRequest;
import com.pulsemeet.dto.RegisterRequest;
import com.pulsemeet.dto.UpdateProfileRequest;
import com.pulsemeet.entity.SysUser;
import com.pulsemeet.mapper.SysUserMapper;
import com.pulsemeet.service.strategy.MembershipValidityCalculator;
import com.pulsemeet.vo.LoginVO;
import com.pulsemeet.vo.UserProfileVO;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;

/**
 * 账号注册、登录退出与会员状态自动同步服务
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class AuthService {

    private final SysUserMapper sysUserMapper;
    private final MembershipValidityCalculator validityCalculator;
    private final MeetingProperties meetingProperties;

    @Transactional(rollbackFor = Exception.class)
    public UserProfileVO register(RegisterRequest request) {
        String normalizedUsername = request.getUsername().trim();
        Long existingCount = sysUserMapper.selectCount(
                new LambdaQueryWrapper<SysUser>().eq(SysUser::getUsername, normalizedUsername)
        );
        if (existingCount != null && existingCount > 0) {
            throw new BusinessException(ErrorCode.USERNAME_EXISTS);
        }

        SysUser user = new SysUser();
        user.setUsername(normalizedUsername);
        user.setPasswordHash(BCrypt.hashpw(request.getPassword(), BCrypt.gensalt()));
        user.setMemberName(request.getMemberName().trim());
        user.setContact(request.getContact().trim());
        // 注册默认强制为普通用户（0），严禁由客户端参数提权
        user.setUserType(0);
        user.setMemberStartTime(null);
        user.setMemberEndTime(null);

        sysUserMapper.insert(user);
        log.info("新用户注册成功: id={}, username={}", user.getId(), user.getUsername());
        return buildUserProfile(user, LocalDateTime.now());
    }

    @Transactional(rollbackFor = Exception.class)
    public LoginVO login(LoginRequest request) {
        String normalizedUsername = request.getUsername().trim();
        SysUser user = sysUserMapper.selectOne(
                new LambdaQueryWrapper<SysUser>().eq(SysUser::getUsername, normalizedUsername)
        );
        if (user == null || !BCrypt.checkpw(request.getPassword(), user.getPasswordHash())) {
            throw new BusinessException(ErrorCode.INVALID_CREDENTIALS);
        }

        LocalDateTime now = LocalDateTime.now();
        syncExpiredMembershipIfNeeded(user, now);

        StpUtil.login(user.getId());
        String tokenValue = StpUtil.getTokenValue();
        log.info("用户登录成功: id={}, username={}", user.getId(), user.getUsername());

        return LoginVO.builder()
                .token(tokenValue)
                .user(buildUserProfile(user, now))
                .build();
    }

    public void logout() {
        if (StpUtil.isLogin()) {
            Object loginId = StpUtil.getLoginIdDefaultNull();
            StpUtil.logout();
            log.info("用户安全退出登录: userId={}", loginId);
        }
    }

    @Transactional(rollbackFor = Exception.class)
    public UserProfileVO getCurrentUserProfile(Long userId) {
        SysUser user = requireUser(userId);
        LocalDateTime now = LocalDateTime.now();
        syncExpiredMembershipIfNeeded(user, now);
        return buildUserProfile(user, now);
    }

    @Transactional(rollbackFor = Exception.class)
    public UserProfileVO updateProfile(Long userId, UpdateProfileRequest request) {
        SysUser user = requireUser(userId);
        user.setMemberName(request.getMemberName().trim());
        user.setContact(request.getContact().trim());
        sysUserMapper.updateById(user);

        LocalDateTime now = LocalDateTime.now();
        syncExpiredMembershipIfNeeded(user, now);
        return buildUserProfile(user, now);
    }

    public SysUser requireUser(Long userId) {
        SysUser user = sysUserMapper.selectById(userId);
        if (user == null) {
            throw new BusinessException(ErrorCode.USER_NOT_FOUND);
        }
        return user;
    }

    /**
     * 核验会员是否已过期，若已过期则自动将数据库 user_type 降级为 0（普通用户）
     */
    public void syncExpiredMembershipIfNeeded(SysUser user, LocalDateTime now) {
        if (user.getUserType() != null && user.getUserType() == 1) {
            boolean active = validityCalculator.isActiveMember(user.getUserType(), user.getMemberEndTime(), now);
            if (!active) {
                user.setUserType(0);
                sysUserMapper.updateById(user);
                log.info("会员有效期已届满，已自动同步为普通用户: userId={}, endTime={}", user.getId(), user.getMemberEndTime());
            }
        }
    }

    public UserProfileVO buildUserProfile(SysUser user, LocalDateTime now) {
        boolean activeMember = validityCalculator.isActiveMember(user.getUserType(), user.getMemberEndTime(), now);
        long remainingDays = activeMember ? validityCalculator.calculateRemainingDays(user.getMemberEndTime(), now) : 0L;
        int maxDurationSec = activeMember
                ? meetingProperties.getLimits().getMemberMaxDurationSec()
                : meetingProperties.getLimits().getNormalMaxDurationSec();

        return UserProfileVO.builder()
                .id(user.getId())
                .username(user.getUsername())
                .memberName(user.getMemberName())
                .contact(user.getContact())
                .userType(activeMember ? 1 : 0)
                .userTypeLabel(activeMember ? "尊享会员" : "普通用户")
                .memberStartTime(user.getMemberStartTime())
                .memberEndTime(user.getMemberEndTime())
                .remainingDays(remainingDays)
                .maxMeetingDurationSec(maxDurationSec)
                .createTime(user.getCreateTime())
                .build();
    }
}
