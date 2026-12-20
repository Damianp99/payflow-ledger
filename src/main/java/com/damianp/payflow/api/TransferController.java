package com.damianp.payflow.api;

import com.damianp.payflow.api.dto.TopUpRequest;
import com.damianp.payflow.api.dto.TransferRequest;
import com.damianp.payflow.api.dto.TransferResponse;
import com.damianp.payflow.service.LedgerTransferService;
import com.damianp.payflow.service.TransferResult;
import jakarta.validation.Valid;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/transfers")
public class TransferController {

    private final LedgerTransferService transferService;

    public TransferController(LedgerTransferService transferService) {
        this.transferService = transferService;
    }

    @PostMapping("/top-up")
    public ResponseEntity<TransferResponse> topUp(
            @RequestHeader("Idempotency-Key") String idempotencyKey,
            @Valid @RequestBody TopUpRequest request
    ) {
        TransferResult result = transferService.topUp(
                idempotencyKey,
                request.accountId(),
                request.amount(),
                request.reference()
        );
        return ResponseEntity.ok()
                .header("Idempotent-Replayed", String.valueOf(result.replayed()))
                .body(TransferResponse.from(result));
    }

    @PostMapping
    public ResponseEntity<TransferResponse> transfer(
            @RequestHeader("Idempotency-Key") String idempotencyKey,
            @Valid @RequestBody TransferRequest request
    ) {
        TransferResult result = transferService.transfer(
                idempotencyKey,
                request.sourceAccountId(),
                request.targetAccountId(),
                request.amount(),
                request.reference()
        );
        return ResponseEntity.ok()
                .header("Idempotent-Replayed", String.valueOf(result.replayed()))
                .body(TransferResponse.from(result));
    }
}
