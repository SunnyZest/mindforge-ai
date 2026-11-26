package com.zest.mindforgeai.controller.user;

import com.zest.mindforgeai.common.result.Result;
import com.zest.mindforgeai.pojo.vo.GrowthTrendVO;
import com.zest.mindforgeai.service.GrowthService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.extern.slf4j.Slf4j;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 用户能力成长曲线。
 *
 * @author crx
 * @since 2026-11-26
 */
@Slf4j
@Tag(name = "用户端-成长曲线")
@RestController
@RequestMapping("/app/growth")
public class GrowthController {

    private final GrowthService growthService;

    public GrowthController(GrowthService growthService) {
        this.growthService = growthService;
    }

    @Operation(summary = "面试得分趋势与错题掌握概览")
    @GetMapping("/trend")
    @PreAuthorize("hasAuthority('app:interview:read')")
    public Result<GrowthTrendVO> trend(@RequestParam(defaultValue = "90") int days) {
        return Result.success(growthService.trend(days));
    }
}
