package com.honeychain.batch;

import com.honeychain.user.UserService;
import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

/** Admin-only blockchain anchoring operations and observability. */
@RestController
@RequestMapping("/api/blockchain/worker")
public class BlockchainOpsController {

    private final BlockchainOpsService ops;
    private final UserService users;

    public BlockchainOpsController(BlockchainOpsService ops, UserService users) {
        this.ops = ops;
        this.users = users;
    }

    @GetMapping("/status")
    public Map<String, Object> status(@AuthenticationPrincipal Jwt jwt) {
        requireAdmin(jwt);
        return ops.status();
    }

    @PostMapping("/run")
    public Map<String, Object> run(@AuthenticationPrincipal Jwt jwt) {
        requireAdmin(jwt);
        return ops.runNow();
    }

    private void requireAdmin(Jwt jwt) {
        if (jwt == null || jwt.getSubject() == null || jwt.getSubject().isBlank()) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Authentication required");
        }
        if (!users.isAdmin(jwt.getSubject())) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Admin role required");
        }
    }
}
