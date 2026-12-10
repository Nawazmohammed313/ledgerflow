"use client";

import { useCallback, useEffect, useState } from "react";
import DataTable from "@/components/DataTable";
import { ErrorState, Loading, RefreshButton } from "@/components/State";
import StatusBadge from "@/components/StatusBadge";
import { api } from "@/lib/api";
import { canRunOperations } from "@/lib/auth";
import type { MatchResult } from "@/lib/types";
import { useApi } from "@/lib/useApi";

/**
 * Reconciliation queue: live match rate, the exception queue, and a
 * run control. Running a reconciliation is a real POST to the API for
 * the chosen value date; results show which rule matched each
 * transaction (EXACT / HEURISTIC / NONE). Unmatched rows stay in the
 * exceptions queue — nothing here auto-posts to the ledger.
 */
export default function ReconciliationPage() {
  const today = new Date().toISOString().slice(0, 10);
  const [date, setDate] = useState(today);
  const [runResult, setRunResult] = useState<MatchResult[] | null>(null);
  const [runError, setRunError] = useState<string | null>(null);
  const [running, setRunning] = useState(false);
  // Role-based UI: running a reconciliation needs OWNER, ADMIN or
  // MEMBER. The API enforces it too (403) — the button is hidden
  // from roles that cannot use it, not instead of the check.
  const [canRun, setCanRun] = useState(false);
  useEffect(() => {
    setCanRun(canRunOperations());
  }, []);
  const fetchAll = useCallback(async () => {
    const [rate, exceptions] = await Promise.all([api.matchRate(), api.exceptions()]);
    return { rate, exceptions };
  }, []);
  const { data, error, loading, refresh } = useApi(fetchAll, [], 60_000);

  async function run() {
    setRunning(true);
    setRunError(null);
    try {
      setRunResult(await api.runReconciliation(date));
      refresh();
    } catch (err) {
      setRunError(err instanceof Error ? err.message : String(err));
    } finally {
      setRunning(false);
    }
  }

  const matched = runResult?.filter((r) => r.matched).length ?? 0;
  return (
    <div>
      <div className="flex flex-wrap items-center justify-between gap-3">
        <div>
          <h1 className="text-2xl font-bold">Reconciliation</h1>
          <p className="mt-1 text-sm text-slate-400">
            Two-phase matching (exact, then heuristic) of bank transactions against invoices.
          </p>
        </div>
        <RefreshButton onClick={refresh} />
      </div>
      {loading ? <Loading label="Loading reconciliation status…" /> : null}
      {error ? <ErrorState error={error} onRetry={refresh} /> : null}
      {data ? (
        <div className="mt-6 grid grid-cols-1 gap-4 sm:grid-cols-2">
          <div className="rounded-lg border border-slate-700/60 bg-slate-800 p-4">
            <p className="text-sm text-slate-400">Match rate</p>
            <p className="mt-1 text-2xl font-semibold">{(data.rate * 100).toFixed(1)}%</p>
            <p className="mt-1 text-xs text-slate-500">
              Matched transactions / all transactions. 100% when none exist yet.
            </p>
          </div>
          <div className="rounded-lg border border-slate-700/60 bg-slate-800 p-4">
            <p className="text-sm text-slate-400">Open exceptions</p>
            <p className="mt-1 text-2xl font-semibold">{data.exceptions.length}</p>
            <p className="mt-1 text-xs text-slate-500">
              <a href="/exceptions" className="underline">
                Open the exceptions queue
              </a>
            </p>
          </div>
        </div>
      ) : null}
      <div className="mt-6 rounded-lg border border-slate-700/60 bg-slate-800 p-4">
        <h2 className="font-semibold">Run reconciliation</h2>
        <div className="mt-3 flex flex-wrap items-center gap-3">
          <label className="text-sm text-slate-300">
            Value date{" "}
            <input
              type="date"
              value={date}
              onChange={(e) => setDate(e.target.value)}
              className="rounded-md border border-slate-600 px-2 py-1.5 text-sm"
            />
          </label>
          <button
            onClick={run}
            disabled={running || !canRun}
            title={canRun ? undefined : "Requires the Owner, Admin or Member role"}
            className="rounded-md bg-blue-600 px-3 py-1.5 text-sm font-medium text-white hover:bg-blue-700 disabled:opacity-50"
          >
            {running ? "Running…" : "Run for this date"}
          </button>
          {!canRun ? (
            <span className="text-xs text-slate-400">
              Your role cannot run reconciliation (Owner, Admin or Member required).
            </span>
          ) : null}
        </div>
        {runError ? (
          <p role="alert" className="mt-3 text-sm text-red-300">
            {runError}
          </p>
        ) : null}
        {runResult ? (
          <>
            <p className="mt-3 text-sm text-slate-300">
              {matched} of {runResult.length} transaction(s) matched for {date}.
            </p>
            <DataTable
              rows={runResult.map((r) => ({ ...r, id: r.bankTransactionId }))}
              emptyMessage="No transactions for this date."
              columns={[
                {
                  header: "Bank transaction",
                  render: (r) => <span className="font-mono text-xs">{r.bankTransactionId}</span>,
                },
                {
                  header: "Invoice",
                  render: (r) =>
                    r.invoiceId ? <span className="font-mono text-xs">{r.invoiceId}</span> : "—",
                },
                { header: "Rule", render: (r) => <StatusBadge status={r.rule} /> },
                { header: "Score", render: (r) => `${(r.score * 100).toFixed(1)}%` },
                { header: "Matched", render: (r) => (r.matched ? "Yes" : "No") },
              ]}
            />
          </>
        ) : null}
      </div>
      <p className="mt-4 text-xs text-slate-500">
        DLQ depth is not exposed by the v0.1 API. Failed metering events are dead-lettered to Kafka;
        replay is a deliberate, audited operation — see <code>docs/runbooks.md</code>.
      </p>
    </div>
  );
}
