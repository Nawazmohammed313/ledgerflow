package com.ledgerflow.app.web;

/**
 * Request-scoped tenant id, carried in a ThreadLocal and always cleared by TenantFilter. The value
 * comes from the X-Tenant-Id header (see ADR 0006). Never store a tenant id in a static field
 * without clearing it — a pooled thread would leak one tenant's data into the next request.
 */
public final class TenantContext {
  public static final String DEFAULT_TENANT = "demo-tenant";
  private static final ThreadLocal<String> CURRENT = new ThreadLocal<>();

  private TenantContext() {}

  public static void set(String tenantId) {
    CURRENT.set(tenantId);
  }

  public static String get() {
    String tenant = CURRENT.get();
    return tenant == null ? DEFAULT_TENANT : tenant;
  }

  public static void clear() {
    CURRENT.remove();
  }
}
