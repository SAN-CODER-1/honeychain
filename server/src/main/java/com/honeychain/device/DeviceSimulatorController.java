package com.honeychain.device;

import com.honeychain.common.CurrentUser;
import com.honeychain.device.DeviceSimulatorService.FactoryDevice;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Size;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

/**
 * Development-only endpoint used by the dashboard ESP32 simulator to seed a factory device.
 * Requires an authenticated dashboard user (Supabase JWT) and only exists when explicitly
 * enabled for local development. Production deployments leave it disabled, so the path 404s.
 */
@RestController
@RequestMapping("/api/dev/simulator")
@ConditionalOnProperty(name = "honeychain.device-simulator.enabled", havingValue = "true")
public class DeviceSimulatorController {

    public record SeedRequest(@Size(max = 60) String model) {}

    private final DeviceSimulatorService service;

    public DeviceSimulatorController(DeviceSimulatorService service) {
        this.service = service;
    }

    @PostMapping("/factory-devices")
    @ResponseStatus(HttpStatus.CREATED)
    public FactoryDevice seedFactoryDevice(@Valid @RequestBody(required = false) SeedRequest request,
                                           @AuthenticationPrincipal Jwt jwt) {
        if (jwt == null) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Authentication required");
        }
        CurrentUser.id(jwt);
        return service.seedFactoryDevice(request == null ? null : request.model());
    }
}
