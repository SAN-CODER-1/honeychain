package com.honeychain.apiary;

import com.honeychain.apiary.ApiaryDtos.Apiary;
import com.honeychain.apiary.ApiaryDtos.UpsertRequest;
import com.honeychain.common.CurrentUser;
import jakarta.validation.Valid;
import java.util.List;
import java.util.Map;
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

@RestController
@RequestMapping("/api/apiaries")
public class ApiaryController {

    private final ApiaryService service;

    public ApiaryController(ApiaryService service) {
        this.service = service;
    }

    @GetMapping
    public Map<String, List<Apiary>> list(@AuthenticationPrincipal Jwt jwt) {
        return Map.of("apiaries", service.list(CurrentUser.id(jwt)));
    }

    @GetMapping("/{id}")
    public Apiary get(@PathVariable UUID id, @AuthenticationPrincipal Jwt jwt) {
        return service.get(id, CurrentUser.id(jwt));
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public Apiary create(@Valid @RequestBody UpsertRequest request, @AuthenticationPrincipal Jwt jwt) {
        return service.create(request, CurrentUser.id(jwt));
    }

    @PutMapping("/{id}")
    public Apiary update(@PathVariable UUID id, @Valid @RequestBody UpsertRequest request,
                         @AuthenticationPrincipal Jwt jwt) {
        return service.update(id, request, CurrentUser.id(jwt));
    }
}
