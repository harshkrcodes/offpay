package com.offpay.sync;

import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/api/v1/sync")
public class SyncController {

    private static final int MAX_BATCH = 500;

    private final BatchSyncService service;

    public SyncController(BatchSyncService service) {
        this.service = service;
    }

    @PostMapping("/batch")
    public BatchSyncResponse sync(@RequestBody List<SyncPacketItem> items) {
        if (items.isEmpty() || items.size() > MAX_BATCH) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "Batch must hold 1 to " + MAX_BATCH + " packets");
        }
        return service.sync(items);
    }
}
