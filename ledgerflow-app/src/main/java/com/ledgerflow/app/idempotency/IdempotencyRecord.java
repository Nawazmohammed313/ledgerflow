package com.ledgerflow.app.idempotency;

import jakarta.persistence.*;
import java.time.Instant;

/** Durable idempotency record. Unique on (scope, key) — the DB enforces replay safety. */
@Entity
@Table(
    name = "idempotency_keys",
    uniqueConstraints = @UniqueConstraint(columnNames = {"scope", "idempotency_key"}))
public class IdempotencyRecord {
  @Id
  @GeneratedValue(strategy = GenerationType.IDENTITY)
  private Long id;

  @Column(nullable = false)
  private String scope;

  @Column(name = "idempotency_key", nullable = false, length = 200)
  private String key;

  @Column(name = "request_fingerprint", nullable = false)
  private String requestFingerprint; // SHA-256 of method + path + body

  @Column(name = "response_body", columnDefinition = "TEXT")
  private String responseBody;

  @Column(name = "response_status")
  private int responseStatus;

  @Column(name = "created_at", nullable = false)
  private Instant createdAt = Instant.now();

  protected IdempotencyRecord() {}

  public IdempotencyRecord(String scope, String key, String requestFingerprint) {
    this.scope = scope;
    this.key = key;
    this.requestFingerprint = requestFingerprint;
  }

  public String getScope() {
    return scope;
  }

  public String getKey() {
    return key;
  }

  public String getRequestFingerprint() {
    return requestFingerprint;
  }

  public String getResponseBody() {
    return responseBody;
  }

  public int getResponseStatus() {
    return responseStatus;
  }

  public void setResponseBody(String body) {
    this.responseBody = body;
  }

  public void setResponseStatus(int status) {
    this.responseStatus = status;
  }
}
