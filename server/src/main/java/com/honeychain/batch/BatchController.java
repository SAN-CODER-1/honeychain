package com.honeychain.batch;

import com.honeychain.batch.BatchDtos.BatchDetail;
import com.honeychain.batch.BatchDtos.BatchList;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/api/batches")
public class BatchController {

    private final BlockchainService blockchain;
    private final BatchService batches;

    public BatchController(BlockchainService blockchain, BatchService batches) {
        this.blockchain = blockchain;
        this.batches = batches;
    }

    @GetMapping
    public BatchList list(@AuthenticationPrincipal Jwt jwt) {
        return batches.list(subject(jwt));
    }

    @GetMapping("/{id}")
    public BatchDetail get(@PathVariable UUID id, @AuthenticationPrincipal Jwt jwt) {
        return batches.get(id, subject(jwt));
    }

    @PostMapping("/{id}/blockchain-records")
    @ResponseStatus(HttpStatus.CREATED)
    public Map<String, Object> createBlockchainRecord(@PathVariable UUID id, @AuthenticationPrincipal Jwt jwt) {
        return blockchain.createRecord(id, subject(jwt));
    }

    private static String subject(Jwt jwt) {
        if (jwt == null) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Authentication required");
        }
        return jwt.getSubject();
    }
}
