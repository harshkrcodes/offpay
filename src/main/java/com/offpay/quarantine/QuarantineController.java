package com.offpay.quarantine;

import java.util.List;
import java.util.NoSuchElementException;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/api/v1/quarantine")
public class QuarantineController {

    public record ResolveRequest(QuarantineCase.Status resolution, String note) { }

    private final QuarantineService service;

    public QuarantineController(QuarantineService service) {
        this.service = service;
    }

    @GetMapping
    public List<QuarantineCase> list() {
        return service.list();
    }

    @PostMapping("/{quarantineId}/resolve")
    public QuarantineCase resolve(@PathVariable("quarantineId") UUID quarantineId,
                                  @RequestBody ResolveRequest request) {
        try {
            return service.resolve(quarantineId, request.resolution(), request.note());
        } catch (IllegalArgumentException e) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, e.getMessage());
        } catch (NoSuchElementException e) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, e.getMessage());
        } catch (IllegalStateException e) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, e.getMessage());
        }
    }
}
