package com.pulsemeet.controller;

import cn.dev33.satoken.stp.StpUtil;
import com.pulsemeet.common.Result;
import com.pulsemeet.dto.LoginRequest;
import com.pulsemeet.dto.RegisterRequest;
import com.pulsemeet.dto.UpdateProfileRequest;
import com.pulsemeet.service.AuthService;
import com.pulsemeet.vo.LoginVO;
import com.pulsemeet.vo.UserProfileVO;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;

@Tag(name = "认证与账号管理")
@RestController
@RequestMapping("/api/auth")
@RequiredArgsConstructor
public class AuthController {

    private final AuthService authService;

    @Operation(summary = "会议用户注册")
    @PostMapping("/register")
    public Result<UserProfileVO> register(@Valid @RequestBody RegisterRequest req) {
        return Result.ok("注册成功", authService.register(req));
    }

    @Operation(summary = "账号密码登录")
    @PostMapping("/login")
    public Result<LoginVO> login(@Valid @RequestBody LoginRequest req) {
        return Result.ok("登录成功", authService.login(req));
    }

    @Operation(summary = "安全退出登录")
    @PostMapping("/logout")
    public Result<Void> logout() {
        authService.logout();
        return Result.ok();
    }

    @Operation(summary = "获取当前登录用户信息及会员态")
    @GetMapping("/me")
    public Result<UserProfileVO> currentUser() {
        return Result.ok(authService.getCurrentUserProfile(StpUtil.getLoginIdAsLong()));
    }

    @Operation(summary = "修改个人资料")
    @PutMapping("/profile")
    public Result<UserProfileVO> updateProfile(@Valid @RequestBody UpdateProfileRequest req) {
        return Result.ok("资料已更新", authService.updateProfile(StpUtil.getLoginIdAsLong(), req));
    }
}
