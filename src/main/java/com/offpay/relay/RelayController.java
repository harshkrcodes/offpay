package com.offpay.relay;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/api/v1/relay")
public class RelayController {

    private final RelayService service;

    public RelayController(RelayService service) {
        this.service = service;
    }

    @PostMapping("/packets")
    public RelayReceiptResponse receive(@RequestBody RelayPacketRequest request) {
        try {
            return service.receive(request);
        } catch (IllegalArgumentException e) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, e.getMessage());
        }
    }
}
