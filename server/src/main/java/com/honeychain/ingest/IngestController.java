package com.honeychain.ingest;

import com.honeychain.ingest.IngestDtos.HealthRequest;
import com.honeychain.ingest.IngestDtos.HeartbeatRequest;
import com.honeychain.ingest.IngestDtos.HeartbeatResponse;
import com.honeychain.ingest.IngestDtos.ReadingRequest;
import jakarta.validation.Valid;
import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;

/** Endpoints called by the ESP32. Auth: X-Device-Token header. */
@RestController
@RequestMapping("/api/ingest")
public class IngestController {

    private final IngestService service;

    public IngestController(IngestService service) {
        this.service = service;
    }

    @PostMapping("/readings")
    @ResponseStatus(HttpStatus.ACCEPTED)
    public Map<String, String> readings(@Valid @RequestBody ReadingRequest body,
                                        @RequestHeader("X-Device-Token") String token) {
        service.recordReading(body, token);
        return Map.of("status", "ok");
    }

    @PostMapping("/health")
    @ResponseStatus(HttpStatus.ACCEPTED)
    public Map<String, String> health(@Valid @RequestBody HealthRequest body,
                                      @RequestHeader("X-Device-Token") String token) {
        service.recordHealth(body, token);
        return Map.of("status", "ok");
    }

    @PostMapping("/heartbeat")
    public HeartbeatResponse heartbeat(@Valid @RequestBody HeartbeatRequest body,
                                       @RequestHeader("X-Device-Token") String token) {
        return service.heartbeat(body, token);
    }
}
