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
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseCookie;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.time.Duration;

@Tag(name = "认证与账号管理")
@RestController
@RequestMapping("/api/auth")
@RequiredArgsConstructor
public class AuthController {

    private final AuthService authService;

    @Value("${sa-token.token-name}")
    private String tokenName;

    @Value("${sa-token.timeout}")
    private long tokenTimeoutSeconds;

    @Operation(summary = "会议用户注册")
    @PostMapping("/register")
    public Result<UserProfileVO> register(@Valid @RequestBody RegisterRequest req) {
        return Result.ok("注册成功", authService.register(req));
    }

    @Operation(summary = "账号密码登录")
    @PostMapping("/login")
    public ResponseEntity<Result<LoginVO>> login(
            @Valid @RequestBody LoginRequest req,
            HttpServletRequest request
    ) {
        LoginVO login = authService.login(req);
        return ResponseEntity.ok()
                .header(HttpHeaders.SET_COOKIE, buildTokenCookie(login.getToken(), request).toString())
                .body(Result.ok("登录成功", login));
    }

    @Operation(summary = "安全退出登录")
    @PostMapping("/logout")
    public ResponseEntity<Result<Void>> logout(HttpServletRequest request) {
        authService.logout();
        return ResponseEntity.ok()
                .header(HttpHeaders.SET_COOKIE, buildTokenCookie("", request, Duration.ZERO).toString())
                .body(Result.ok());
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

    private ResponseCookie buildTokenCookie(String token, HttpServletRequest request) {
        return buildTokenCookie(token, request, Duration.ofSeconds(tokenTimeoutSeconds));
    }

    private ResponseCookie buildTokenCookie(String token, HttpServletRequest request, Duration maxAge) {
        return ResponseCookie.from(tokenName, token)
                .httpOnly(true)
                .secure(request.isSecure())
                .path("/api")
                .sameSite("Strict")
                .maxAge(maxAge)
                .build();
    }
}
