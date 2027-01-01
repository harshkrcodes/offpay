package com.offpay.allowance;

import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/allowances")
@RequiredArgsConstructor
public class AllowanceController {

    private final OfflineAllowanceService allowanceService;

    @PostMapping("/lock")
    public ResponseEntity<OfflineAllowanceResponse> lock(@Valid @RequestBody LockOfflineAllowanceRequest request) {
        return ResponseEntity.status(HttpStatus.CREATED).body(allowanceService.lockAllowance(request));
    }
}
