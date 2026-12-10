"use client";

import { useCallback } from "react";
import DataTable from "@/components/DataTable";
import { ErrorState, Loading, RefreshButton } from "@/components/State";
import { api } from "@/lib/api";
import { formatCents } from "@/lib/types";
import { useApi } from "@/lib/useApi";

export default function ExceptionsPage() {
  const { data, error, loading, refresh } = useApi(useCallback(() => api.exceptions(), []));
  return (
    <div>
      <div className="flex flex-wrap items-center justify-between gap-3">
        <div>
          <h1 className="text-2xl font-bold">Reconciliation exceptions</h1>
          <p className="mt-1 text-sm text-slate-400">
            Bank transactions that matched no invoice (exact or heuristic). Review them here — they
            are never auto-posted.
          </p>
        </div>
        <RefreshButton onClick={refresh} />
      </div>
      {loading ? <Loading label="Loading exceptions…" /> : null}
      {error ? <ErrorState error={error} onRetry={refresh} /> : null}
      {!loading && !error ? (
        <DataTable
          rows={data ?? []}
          emptyMessage="Queue is clear — every bank transaction matched an invoice."
          columns={[
            { header: "ID", render: (t) => <span className="font-mono text-xs">{t.id}</span> },
            {
              header: "Reference",
              render: (t) => <span className="font-mono text-xs">{t.reference}</span>,
            },
            { header: "Amount", render: (t) => formatCents(t.amountCents, t.currency) },
            { header: "Value date", render: (t) => t.valueDate },
            { header: "Payee", render: (t) => t.payeeName ?? "—" },
            {
              header: "Match score",
              render: (t) => (t.matchScore == null ? "—" : `${(t.matchScore * 100).toFixed(1)}%`),
            },
          ]}
        />
      ) : null}
    </div>
  );
}
