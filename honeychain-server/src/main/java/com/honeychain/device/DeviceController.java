package com.honeychain.device;

import com.honeychain.common.CurrentUser;
import com.honeychain.device.DeviceDtos.CreateRequest;
import com.honeychain.device.DeviceDtos.Device;
import com.honeychain.device.DeviceDtos.UpdateRequest;
import com.honeychain.device.DeviceProvisioningDtos.RevokeResponse;
import com.honeychain.device.DeviceProvisioningDtos.RotateResponse;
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
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/devices")
public class DeviceController {

    private final DeviceService service;
    private final DeviceProvisioningService provisioning;

    public DeviceController(DeviceService service, DeviceProvisioningService provisioning) {
        this.service = service;
        this.provisioning = provisioning;
    }

    @GetMapping
    public Map<String, List<Device>> list(@RequestParam(required = false) UUID hiveId,
                                          @AuthenticationPrincipal Jwt jwt) {
        return Map.of("devices", service.list(CurrentUser.id(jwt), hiveId));
    }

    @GetMapping("/{id}")
    public Device get(@PathVariable UUID id, @AuthenticationPrincipal Jwt jwt) {
        return service.get(id, CurrentUser.id(jwt));
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public Device create(@Valid @RequestBody CreateRequest request, @AuthenticationPrincipal Jwt jwt) {
        return service.create(request, CurrentUser.id(jwt));
    }

    @PutMapping("/{id}")
    public Device update(@PathVariable UUID id, @Valid @RequestBody UpdateRequest request,
                         @AuthenticationPrincipal Jwt jwt) {
        return service.update(id, request, CurrentUser.id(jwt));
    }

    /** Queues a credential rotation. The new token is delivered only to the device. */
    @PostMapping("/{id}/token/rotate")
    public RotateResponse rotate(@PathVariable UUID id, @AuthenticationPrincipal Jwt jwt) {
        return provisioning.rotate(id, CurrentUser.id(jwt));
    }

    /** Immediately revokes all credentials for an owned device. Returns no secrets. */
    @PostMapping("/{id}/token/revoke")
    public RevokeResponse revoke(@PathVariable UUID id, @AuthenticationPrincipal Jwt jwt) {
        return provisioning.revoke(id, CurrentUser.id(jwt));
    }
}
