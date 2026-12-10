package com.ledgerflow.metering;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

/**
 * Metering endpoints. Ingesting a usage event is an operational write (OWNER, ADMIN or MEMBER);
 * reads need any authenticated role (see docs/security.md).
 */
@RestController
@RequestMapping("/api/v1/metering")
@Tag(name = "Metering")
@SecurityRequirement(name = "bearerAuth")
public class MeteringController {
  private final MeteringService service;

  public MeteringController(MeteringService service) {
    this.service = service;
  }

  public record IngestRequest(
      String eventId, String subscriptionId, String metric, long quantity) {}

  @Operation(
      summary = "Ingest one usage event",
      description =
          "Deduplicated on eventId: a replay returns 200 with "
              + "\"duplicate — already recorded\" and is not counted again. "
              + "quantity must be >= 0 — a negative quantity is rejected, never "
              + "silently subtracted from a billable total.")
  @ApiResponses({
    @ApiResponse(
        responseCode = "201",
        description = "Event accepted (first sight of this eventId)"),
    @ApiResponse(
        responseCode = "200",
        description = "Duplicate eventId — already recorded, not counted again"),
    @ApiResponse(
        responseCode = "400",
        description = "Validation failed (blank eventId/subscriptionId/metric, negative quantity)"),
    @ApiResponse(responseCode = "401", description = "Missing or invalid Bearer token"),
    @ApiResponse(responseCode = "403", description = "Caller lacks OWNER, ADMIN or MEMBER")
  })
  @PostMapping("/events")
  @PreAuthorize("hasAnyRole('OWNER', 'ADMIN', 'MEMBER')")
  public ResponseEntity<String> ingest(@RequestBody IngestRequest req) {
    boolean isNew =
        service.ingest(
            new UsageEvent(req.eventId(), req.subscriptionId(), req.metric(), req.quantity()));
    return isNew
        ? ResponseEntity.status(201).body("accepted")
        : ResponseEntity.ok("duplicate — already recorded");
  }

  @Operation(summary = "Total usage quantity for a subscription + metric")
  @ApiResponses({
    @ApiResponse(
        responseCode = "200",
        description = "Total quantity (0 when nothing recorded)",
        content = @Content(schema = @Schema(type = "integer", format = "int64"))),
    @ApiResponse(responseCode = "401", description = "Missing or invalid Bearer token")
  })
  @GetMapping("/subscriptions/{id}/usage")
  @PreAuthorize("isAuthenticated()")
  public long total(
      @PathVariable String id,
      @Parameter(description = "Metric name, e.g. api_calls", example = "api_calls") @RequestParam
          String metric) {
    return service.totalQuantity(id, metric);
  }
}
