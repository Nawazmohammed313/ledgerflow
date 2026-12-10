package com.ledgerflow.ledger;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import java.util.List;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

/**
 * Double-entry ledger endpoints. Posting needs OWNER or ADMIN; reads need any authenticated role
 * (see docs/security.md). Note: ledger rows are not yet tenant-partitioned (ADR 0006) — the
 * endpoints are authenticated and role-gated, but per-tenant separation of ledger rows is a roadmap
 * item, not a claim.
 */
@RestController
@RequestMapping("/api/v1/ledger")
@Tag(name = "Ledger")
@SecurityRequirement(name = "bearerAuth")
public class LedgerController {
  private final LedgerService service;

  public LedgerController(LedgerService service) {
    this.service = service;
  }

  public record PostLine(LedgerAccount account, long debitCents, long creditCents) {}

  public record PostRequest(String reference, @Valid List<PostLine> lines) {}

  @Operation(
      summary = "Post a balanced double-entry posting",
      description =
          "Debits must equal credits or the posting is rejected with 422 "
              + "and nothing is written. The entry is append-only and hash-chained "
              + "to the previous entry. Send Idempotency-Key to make retries safe.")
  @ApiResponses({
    @ApiResponse(
        responseCode = "201",
        description = "Posting written",
        content = @Content(schema = @Schema(implementation = LedgerEntry.class))),
    @ApiResponse(
        responseCode = "400",
        description = "Validation failed (missing reference or lines)"),
    @ApiResponse(responseCode = "401", description = "Missing or invalid Bearer token"),
    @ApiResponse(responseCode = "403", description = "Caller lacks OWNER or ADMIN"),
    @ApiResponse(
        responseCode = "409",
        description = "Idempotency-Key already used with a different request"),
    @ApiResponse(responseCode = "422", description = "Unbalanced posting: debits != credits")
  })
  @PostMapping("/postings")
  @PreAuthorize("hasAnyRole('OWNER', 'ADMIN')")
  public ResponseEntity<LedgerEntry> post(@Valid @RequestBody PostRequest req) {
    List<LedgerLine> lines =
        req.lines().stream()
            .map(l -> new LedgerLine(l.account(), l.debitCents(), l.creditCents()))
            .toList();
    return ResponseEntity.status(201).body(service.post(req.reference(), lines));
  }

  @Operation(summary = "Balance of one ledger account, in cents")
  @ApiResponses({
    @ApiResponse(responseCode = "200", description = "Balance in cents (may be negative)"),
    @ApiResponse(responseCode = "401", description = "Missing or invalid Bearer token")
  })
  @GetMapping("/accounts/{account}/balance")
  @PreAuthorize("isAuthenticated()")
  public long balance(@PathVariable LedgerAccount account) {
    return service.balanceCents(account);
  }

  @Operation(
      summary = "Verify the ledger hash chain",
      description =
          "Recomputes every entry hash from genesis. Returns false (still 200) "
              + "when any entry has been tampered with.")
  @ApiResponses({
    @ApiResponse(
        responseCode = "200",
        description = "true when the chain is intact, false otherwise"),
    @ApiResponse(responseCode = "401", description = "Missing or invalid Bearer token")
  })
  @GetMapping("/verify-chain")
  @PreAuthorize("isAuthenticated()")
  public boolean verifyChain() {
    return service.verifyChain();
  }
}
