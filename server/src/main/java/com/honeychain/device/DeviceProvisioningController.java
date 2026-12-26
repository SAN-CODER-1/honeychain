package com.honeychain.device;

import com.honeychain.common.CurrentUser;
import com.honeychain.device.DeviceProvisioningDtos.BootstrapRequest;
import com.honeychain.device.DeviceProvisioningDtos.BootstrapResponse;
import com.honeychain.device.DeviceProvisioningDtos.ClaimRequest;
import com.honeychain.device.DeviceProvisioningDtos.ClaimResponse;
import com.honeychain.device.DeviceProvisioningDtos.CredentialExchangeRequest;
import com.honeychain.device.DeviceProvisioningDtos.CredentialExchangeResponse;
import com.honeychain.device.DeviceProvisioningDtos.DiscoveredResponse;
import com.honeychain.device.DeviceProvisioningDtos.StatusResponse;
import com.honeychain.device.DeviceProvisioningDtos.VerifyPinRequest;
import com.honeychain.device.DeviceProvisioningDtos.VerifyPinResponse;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** Device-facing bootstrap/poll endpoints and farmer-facing discovery/claim endpoints. */
@RestController
@RequestMapping("/api/device-provisioning")
public class DeviceProvisioningController {

    private final DeviceProvisioningService service;

    public DeviceProvisioningController(DeviceProvisioningService service) {
        this.service = service;
    }

    /** ESP32 calls this once over HTTPS after the captive portal has joined Wi-Fi. */
    @PostMapping("/bootstrap")
    @ResponseStatus(HttpStatus.CREATED)
    public BootstrapResponse bootstrap(@Valid @RequestBody BootstrapRequest request) {
        return service.bootstrap(request);
    }

    /** ESP32 polls with its short-lived setup token; the device token is returned once. */
    @GetMapping("/status")
    public StatusResponse status(
            @RequestHeader("X-Device-Setup-Token") String setupToken,
            @RequestParam("device_uid") String deviceUid) {
        return service.status(setupToken, deviceUid);
    }

    /** ESP32 exchanges the current token for a rotated one requested by the farmer. */
    @PostMapping("/credential-exchange")
    public CredentialExchangeResponse exchange(
            @RequestHeader("X-Device-Token") String token,
            @Valid @RequestBody CredentialExchangeRequest request) {
        return service.exchange(request.deviceUid(), token);
    }

    /** Farmer-visible discovered sensors. No IDs, hashes, sessions, or endpoints. */
    @GetMapping("/discovered")
    public DiscoveredResponse discovered(@AuthenticationPrincipal Jwt jwt) {
        if (jwt == null) {
            throw new org.springframework.web.server.ResponseStatusException(
                    HttpStatus.UNAUTHORIZED, "Authentication required");
        }
        CurrentUser.id(jwt);
        return service.discovered();
    }

    /** Farmer proves possession of the printed physical PIN before assigning a hive. */
    @PostMapping("/verify-pin")
    public VerifyPinResponse verifyPin(@Valid @RequestBody VerifyPinRequest request,
                                       @AuthenticationPrincipal Jwt jwt) {
        return service.verifyPin(request, CurrentUser.id(jwt));
    }

    @PostMapping("/claim")
    public ClaimResponse claim(@Valid @RequestBody ClaimRequest request,
                               @AuthenticationPrincipal Jwt jwt) {
        return service.claim(request, CurrentUser.id(jwt));
    }
}
