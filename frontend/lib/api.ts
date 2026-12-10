import type {
  BankTransaction,
  DashboardSummary,
  Invoice,
  LedgerAccount,
  MatchResult,
  Subscription,
} from "./types";
import { API_BASE as BASE, clearTokens, getToken, refreshTokens } from "./auth";

/** Error carrying the HTTP status so pages can explain 401/403/404 distinctly. */
export class ApiError extends Error {
  status: number;
  constructor(path: string, status: number) {
    super(
      status === 401
        ? `API ${path} needs a valid sign-in (HTTP 401). Your session may have expired — sign in again on /login.`
        : status === 403
          ? `API ${path} forbade this action (HTTP 403). Your role cannot do this — see the endpoint matrix in SECURITY.md.`
          : `API ${path} failed: HTTP ${status}`,
    );
    this.status = status;
  }
}

async function request<T>(path: string, init?: RequestInit, retried = false): Promise<T> {
  const headers: Record<string, string> = { "Content-Type": "application/json" };
  const token = getToken();
  if (token) headers["Authorization"] = `Bearer ${token}`;
  const res = await fetch(`${BASE}${path}`, {
    ...init,
    headers: { ...headers, ...(init?.headers as Record<string, string> | undefined) },
    cache: "no-store",
  });
  if (res.status === 401 && !retried) {
    // Access token expired (15 min): rotate the refresh token once and retry.
    // If rotation fails the session is dead — clear it and send the user to sign in.
    if (await refreshTokens()) return request<T>(path, init, true);
    clearTokens();
    if (typeof window !== "undefined" && !window.location.pathname.startsWith("/login")) {
      window.location.href = "/login";
    }
  }
  if (!res.ok) throw new ApiError(path, res.status);
  if (res.status === 204) return undefined as T;
  const text = await res.text();
  return text ? (JSON.parse(text) as T) : (undefined as T);
}

async function get<T>(path: string): Promise<T> {
  return request<T>(path);
}

async function post<T>(path: string): Promise<T> {
  return request<T>(path, { method: "POST" });
}

export const api = {
  dashboard: () => get<DashboardSummary>("/api/v1/dashboard/summary"),
  subscriptions: () => get<Subscription[]>("/api/v1/subscriptions"),
  invoices: () => get<Invoice[]>("/api/v1/invoices"),
  exceptions: () => get<BankTransaction[]>("/api/v1/reconciliation/exceptions"),
  /** Overall match rate, 0.0-1.0. 1.0 when there are no transactions yet. */
  matchRate: () => get<number>("/api/v1/reconciliation/match-rate"),
  /** Runs two-phase matching for one value date; returns one result per transaction. */
  runReconciliation: (date: string) =>
    post<MatchResult[]>(`/api/v1/reconciliation/run?date=${encodeURIComponent(date)}`),
  /** Hash-chain integrity check for the double-entry ledger. */
  verifyChain: () => get<boolean>("/api/v1/ledger/verify-chain"),
  /** Balance in cents for one ledger account (ACCOUNTS_RECEIVABLE, CASH, ...). */
  ledgerBalance: (account: LedgerAccount) =>
    get<number>(`/api/v1/ledger/accounts/${account}/balance`),
  /** Total usage quantity for a subscription + metric (metering module). */
  meteringUsage: (subscriptionId: string, metric: string) =>
    get<number>(
      `/api/v1/metering/subscriptions/${encodeURIComponent(subscriptionId)}/usage?metric=${encodeURIComponent(metric)}`,
    ),
};
export { BASE as apiBaseUrl };
