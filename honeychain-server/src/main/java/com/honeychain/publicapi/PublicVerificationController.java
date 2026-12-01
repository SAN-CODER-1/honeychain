package com.honeychain.publicapi;

import com.honeychain.publicapi.PublicDtos.PublicBatch;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/public")
public class PublicVerificationController {

    private final PublicVerificationService service;

    public PublicVerificationController(PublicVerificationService service) {
        this.service = service;
    }

    @GetMapping("/verify/{batchCode}")
    public PublicBatch verify(@PathVariable String batchCode) {
        return service.verify(batchCode);
    }
}
