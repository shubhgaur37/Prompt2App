package com.Shubh.Projects.Prompt2App.controller;

import com.Shubh.Projects.Prompt2App.dto.subscription.PlanLimitsResponse;
import com.Shubh.Projects.Prompt2App.dto.subscription.UsageTodayResponse;
import com.Shubh.Projects.Prompt2App.service.UsageService;
import com.Shubh.Projects.Prompt2App.security.AuthUtil;
import org.springframework.web.bind.annotation.RequestParam;
import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;
import lombok.experimental.FieldDefaults;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequiredArgsConstructor
@RequestMapping("/api/usage")
@FieldDefaults(makeFinal = true, level = AccessLevel.PRIVATE)
public class UsageController {
    UsageService usageService;
    AuthUtil authUtil;

    @GetMapping("/today")
    public ResponseEntity<UsageTodayResponse> getTodayUsage(@RequestParam(required = false) Long projectId) {
        return ResponseEntity.ok(usageService.getTodayUsageOfUser(authUtil.getCurrentUserId(), projectId));
    }

    @GetMapping("/limit")
    public ResponseEntity<PlanLimitsResponse> getPlanLimits() {
        Long userId = authUtil.getCurrentUserId();
        return ResponseEntity.ok(usageService.getCurrentSubscriptionLimitsOfUser(userId));
    }
}
