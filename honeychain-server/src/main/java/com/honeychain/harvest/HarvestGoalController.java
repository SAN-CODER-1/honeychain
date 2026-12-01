package com.honeychain.harvest;

import com.honeychain.harvest.HarvestGoalDtos.BaselineResetRequest;
import com.honeychain.harvest.HarvestGoalDtos.GoalUpsertRequest;
import com.honeychain.harvest.HarvestGoalDtos.ProgressResponse;
import com.honeychain.harvest.HarvestGoalDtos.StartHarvestResponse;
import jakarta.validation.Valid;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** Goal tracking and manual harvest preparation for an owned hive. */
@RestController
@RequestMapping("/api/hives/{hiveId}/harvest-goal")
public class HarvestGoalController {

    private final HarvestGoalService service;

    public HarvestGoalController(HarvestGoalService service) {
        this.service = service;
    }

    @GetMapping
    public ProgressResponse progress(@PathVariable UUID hiveId, @AuthenticationPrincipal Jwt jwt) {
        return service.progress(hiveId, jwt.getSubject());
    }

    @PutMapping
    public ProgressResponse upsert(@PathVariable UUID hiveId,
                                   @Valid @RequestBody GoalUpsertRequest body,
                                   @AuthenticationPrincipal Jwt jwt) {
        return service.upsert(hiveId, body, jwt.getSubject());
    }

    @PostMapping("/reset-baseline")
    public ProgressResponse resetBaseline(@PathVariable UUID hiveId,
                                          @Valid @RequestBody(required = false) BaselineResetRequest body,
                                          @AuthenticationPrincipal Jwt jwt) {
        return service.resetBaseline(hiveId,
                body == null ? new BaselineResetRequest(null) : body, jwt.getSubject());
    }

    @PostMapping("/start-harvest")
    @ResponseStatus(HttpStatus.CREATED)
    public StartHarvestResponse startHarvest(@PathVariable UUID hiveId,
                                             @AuthenticationPrincipal Jwt jwt) {
        return service.startHarvest(hiveId, jwt.getSubject());
    }
}
