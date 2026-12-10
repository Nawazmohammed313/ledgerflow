package com.ledgerflow.app.web;

import com.ledgerflow.app.resilience.MeteringServiceClient;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.util.Map;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Read-only usage queries, proxied to the metering service.
 *
 * <p>This is the billing side's only synchronous dependency on metering (ADR 0011): a pricing read.
 * It is a read, so it is safe to retry and safe to fail: when metering is down the endpoint returns
 * 503 ({@code MeteringUnavailableException}, mapped by {@code GlobalExceptionHandler}) and the
 * caller prices from the last confirmed total instead. A billing write is never gated on this
 * endpoint.
 */
@RestController
@RequestMapping("/api/v1/metering-usage")
@Tag(name = "Metering")
@SecurityRequirement(name = "bearerAuth")
public class MeteringUsageController {

  private final MeteringServiceClient metering;

  public MeteringUsageController(MeteringServiceClient metering) {
    this.metering = metering;
  }

  @Operation(
      summary = "Total usage for a subscription + metric (via the metering service)",
      description =
          "Read-only pricing read, proxied to the metering service. When "
              + "metering is down the endpoint returns 503 and the caller prices "
              + "from the last confirmed total instead.")
  @ApiResponses({
    @ApiResponse(responseCode = "200", description = "subscriptionId, metric and totalQuantity"),
    @ApiResponse(responseCode = "401", description = "Missing or invalid Bearer token"),
    @ApiResponse(responseCode = "503", description = "Metering service unavailable")
  })
  @GetMapping("/{subscriptionId}")
  @PreAuthorize("isAuthenticated()")
  public ResponseEntity<Map<String, Object>> total(
      @PathVariable String subscriptionId,
      @Parameter(description = "Metric name, e.g. api_calls", example = "api_calls") @RequestParam
          String metric) {
    long total = metering.totalUsage(subscriptionId, metric);
    return ResponseEntity.ok(
        Map.of(
            "subscriptionId", subscriptionId,
            "metric", metric,
            "totalQuantity", total));
  }
}
