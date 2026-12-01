package com.honeychain.batch;

import static org.hamcrest.Matchers.containsString;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.honeychain.config.SecurityConfig;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpStatus;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.web.server.ResponseStatusException;

@WebMvcTest(BatchController.class)
@Import(SecurityConfig.class)
@TestPropertySource(properties = {
        "spring.security.oauth2.resourceserver.jwt.jwk-set-uri=http://localhost/jwks",
        "DB_URL=jdbc:postgresql://localhost:5432/test",
        "DB_USER=test",
        "DB_PASSWORD=test",
        "SUPABASE_URL=http://localhost"
})
class BatchControllerTest {

    private static final String TOKEN = "batch-test-token";
    private static final String SUB = "11111111-1111-4111-8111-111111111111";

    private final UUID batchId = UUID.fromString("33333333-3333-4333-8333-333333333333");
    private final UUID recordId = UUID.fromString("44444444-4444-4444-8444-444444444444");

    @Autowired
    private MockMvc mockMvc;

    @MockBean
    private BlockchainService blockchain;

    @MockBean
    private BatchService batches;

    @MockBean
    private JwtDecoder jwtDecoder;

    @BeforeEach
    void stubJwtDecoder() {
        Jwt jwt = Jwt.withTokenValue(TOKEN)
                .header("alg", "RS256")
                .claim("sub", SUB)
                .issuedAt(Instant.now())
                .expiresAt(Instant.now().plusSeconds(600))
                .build();
        when(jwtDecoder.decode(TOKEN)).thenReturn(jwt);
    }

    @Test
    void createBlockchainRecordReturnsCreatedForOwnedBatch() throws Exception {
        when(blockchain.createRecord(batchId, SUB)).thenReturn(Map.of(
                "blockchain_record_id", recordId,
                "data_hash", "abc123",
                "snapshot_version", 1));

        mockMvc.perform(post("/api/batches/" + batchId + "/blockchain-records")
                        .header("Authorization", "Bearer " + TOKEN))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.blockchain_record_id").value(recordId.toString()))
                .andExpect(jsonPath("$.data_hash").value("abc123"))
                .andExpect(jsonPath("$.snapshot_version").value(1));

        verify(blockchain).createRecord(batchId, SUB);
    }

    @Test
    void createBlockchainRecordReturnsNotFoundForForeignBatch() throws Exception {
        when(blockchain.createRecord(eq(batchId), any())).thenThrow(
                new ResponseStatusException(HttpStatus.NOT_FOUND, "Batch not found"));

        mockMvc.perform(post("/api/batches/" + batchId + "/blockchain-records")
                        .header("Authorization", "Bearer " + TOKEN))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.error", containsString("Batch not found")));
    }

    @Test
    void missingJwtIsUnauthorized() throws Exception {
        mockMvc.perform(post("/api/batches/" + batchId + "/blockchain-records"))
                .andExpect(status().isUnauthorized());
        verifyNoInteractions(blockchain);
    }
}
