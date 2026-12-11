package com.pulsemeet.controller;

import cn.dev33.satoken.stp.StpUtil;
import com.pulsemeet.common.Result;
import com.pulsemeet.dto.RechargeRequest;
import com.pulsemeet.service.MembershipService;
import com.pulsemeet.vo.MembershipPlanVO;
import com.pulsemeet.vo.RechargeLogVO;
import com.pulsemeet.vo.RechargeResultVO;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;

import java.util.List;

@Tag(name = "会员套餐与模拟充值")
@RestController
@RequestMapping("/api/membership")
@RequiredArgsConstructor
public class MembershipController {

    private final MembershipService membershipService;

    @Operation(summary = "查询会员套餐列表（月/季/年）")
    @GetMapping("/plans")
    public Result<List<MembershipPlanVO>> plans() {
        return Result.ok(membershipService.listPlans());
    }

    @Operation(summary = "模拟支付并开通/续费会员")
    @PostMapping("/recharge")
    public Result<RechargeResultVO> recharge(@Valid @RequestBody RechargeRequest req) {
        long uid = StpUtil.getLoginIdAsLong();
        return Result.ok("充值成功，会员时长已即时生效", membershipService.recharge(uid, req.getPlanCode()));
    }

    @Operation(summary = "查询当前用户的会员充值记录")
    @GetMapping("/logs")
    public Result<List<RechargeLogVO>> logs() {
        return Result.ok(membershipService.listUserRechargeLogs(StpUtil.getLoginIdAsLong()));
    }
}
