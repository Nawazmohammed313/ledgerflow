"use client";

import { useCallback, useState } from "react";
import { ErrorState, Loading, RefreshButton } from "@/components/State";
import { api } from "@/lib/api";
import { formatCents, LEDGER_ACCOUNTS, type LedgerAccount } from "@/lib/types";
import { useApi } from "@/lib/useApi";

/**
 * Double-entry ledger: hash-chain verification plus per-account
 * balances. The ledger is append-only — this page reads only; posting
 * is done through POST /api/v1/ledger/postings (see README demo curls).
 */
export default function LedgerPage() {
  const [account, setAccount] = useState<LedgerAccount>("ACCOUNTS_RECEIVABLE");
  const [balance, setBalance] = useState<number | null>(null);
  const [balanceError, setBalanceError] = useState<string | null>(null);
  const [balanceLoading, setBalanceLoading] = useState(false);
  const { data, error, loading, refresh } = useApi(useCallback(() => api.verifyChain(), []));

  async function loadBalance() {
    setBalanceLoading(true);
    setBalanceError(null);
    try {
      setBalance(await api.ledgerBalance(account));
    } catch (err) {
      setBalanceError(err instanceof Error ? err.message : String(err));
    } finally {
      setBalanceLoading(false);
    }
  }

  return (
    <div>
      <div className="flex flex-wrap items-center justify-between gap-3">
        <div>
          <h1 className="text-2xl font-bold">Ledger</h1>
          <p className="mt-1 text-sm text-slate-400">
            Append-only double-entry ledger. Entries are hash-chained; a correction is a new
            reversing entry.
          </p>
        </div>
        <RefreshButton onClick={refresh} />
      </div>
      {loading ? <Loading label="Verifying the hash chain…" /> : null}
      {error ? <ErrorState error={error} onRetry={refresh} /> : null}
      {data !== null && data !== undefined ? (
        <div
          className={`mt-6 rounded-lg border p-4 text-sm ${data ? "border-emerald-800/60 bg-emerald-950/50 text-emerald-200" : "border-red-800/60 bg-red-950/50 text-red-200"}`}
        >
          <p className="font-semibold">
            Hash chain: {data ? "valid" : "INVALID — investigate before posting anything"}
          </p>
          <p className="mt-1">GET /api/v1/ledger/verify-chain returned {String(data)}.</p>
        </div>
      ) : null}
      <div className="mt-6 rounded-lg border border-slate-700/60 bg-slate-800 p-4">
        <h2 className="font-semibold">Account balance</h2>
        <div className="mt-3 flex flex-wrap items-center gap-3">
          <select
            value={account}
            onChange={(e) => setAccount(e.target.value as LedgerAccount)}
            aria-label="Ledger account"
            className="rounded-md border border-slate-600 px-3 py-1.5 text-sm"
          >
            {LEDGER_ACCOUNTS.map((a) => (
              <option key={a} value={a}>
                {a}
              </option>
            ))}
          </select>
          <button
            onClick={loadBalance}
            disabled={balanceLoading}
            className="rounded-md bg-blue-600 px-3 py-1.5 text-sm font-medium text-white hover:bg-blue-700 disabled:opacity-50"
          >
            {balanceLoading ? "Loading…" : "Show balance"}
          </button>
          {balance !== null ? (
            <p className="text-sm">
              Balance: <strong>{formatCents(balance)}</strong>
            </p>
          ) : null}
        </div>
        {balanceError ? (
          <p role="alert" className="mt-3 text-sm text-red-300">
            {balanceError}
          </p>
        ) : null}
        <p className="mt-3 text-xs text-slate-500">
          There is no list endpoint for ledger entries in v0.1, so this page shows verification and
          balances only; entries are visible via the API and the hash chain proves completeness.
        </p>
      </div>
    </div>
  );
}
