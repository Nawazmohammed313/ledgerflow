export interface DashboardSummary {
  activeSubscriptions: number;
  mrrCents: number;
  openInvoices: number;
  exceptionCount: number;
  matchRate: number; // 0.0–1.0
  p99LatencyMs: number | null; // null = no benchmark run yet — never a guessed value
}

export interface Subscription {
  id: string;
  customerId: string;
  planCode: string;
  status: "TRIALING" | "ACTIVE" | "PAST_DUE" | "CANCELLED";
  quantity: number;
  currentPeriodStart: string;
  currentPeriodEnd: string;
}

export interface Invoice {
  id: string;
  subscriptionId: string;
  status: "DRAFT" | "OPEN" | "PAID" | "VOID";
  amountCents: number;
  currency: string;
  dueDate: string | null;
}

export interface BankTransaction {
  id: string;
  reference: string;
  amountCents: number;
  currency: string;
  valueDate: string;
  payeeName: string | null;
  status: "PENDING" | "MATCHED" | "EXCEPTION";
  matchedInvoiceId: string | null;
  matchScore: number | null;
}

export interface MatchResult {
  bankTransactionId: string;
  invoiceId: string | null;
  score: number; // 0.0–1.0
  rule: "EXACT" | "HEURISTIC" | "NONE";
  matched: boolean;
}

export type LedgerAccount =
  | "ACCOUNTS_RECEIVABLE"
  | "SUBSCRIPTION_REVENUE"
  | "CASH"
  | "REFUNDS_PAYABLE"
  | "TAX_PAYABLE";

export const LEDGER_ACCOUNTS: LedgerAccount[] = [
  "ACCOUNTS_RECEIVABLE",
  "SUBSCRIPTION_REVENUE",
  "CASH",
  "REFUNDS_PAYABLE",
  "TAX_PAYABLE",
];

/** Format integer cents as dollars, e.g. 4999 -> "$49.99". */
export function formatCents(cents: number, currency = "USD"): string {
  return new Intl.NumberFormat("en-US", {
    style: "currency",
    currency,
  }).format(cents / 100);
}

/** Count occurrences of a string key, for charts and summary rows. */
export function countBy<T>(rows: T[], key: (row: T) => string): { label: string; value: number }[] {
  const counts = new Map<string, number>();
  for (const row of rows) counts.set(key(row), (counts.get(key(row)) ?? 0) + 1);
  return Array.from(counts.entries())
    .map(([label, value]) => ({ label, value }))
    .sort((a, b) => b.value - a.value);
}
