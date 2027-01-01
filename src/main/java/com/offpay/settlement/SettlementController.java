package com.offpay.settlement;

import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/settlements")
@RequiredArgsConstructor
public class SettlementController {

    private final SettlementService settlementService;

    /** 201 for a newly settled payment, 200 when the cached result of an earlier identical request is replayed. */
    @PostMapping("/execute")
    public ResponseEntity<SettlementResponse> execute(@Valid @RequestBody ExecuteSettlementRequest request) {
        SettlementResponse response = settlementService.execute(request);
        return ResponseEntity.status(response.replayed() ? HttpStatus.OK : HttpStatus.CREATED).body(response);
    }
}
