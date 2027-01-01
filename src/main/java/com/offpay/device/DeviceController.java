package com.offpay.device;

import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/devices")
@RequiredArgsConstructor
public class DeviceController {

    private final DeviceKeyService deviceKeyService;

    /** 201 on first registration, 200 when an existing device is re-registered / its key rotated. */
    @PostMapping("/register")
    public ResponseEntity<DeviceRegistrationResponse> register(@Valid @RequestBody RegisterDeviceRequest request) {
        DeviceRegistrationResponse response = deviceKeyService.register(request);
        return ResponseEntity.status(response.created() ? HttpStatus.CREATED : HttpStatus.OK).body(response);
    }
}
