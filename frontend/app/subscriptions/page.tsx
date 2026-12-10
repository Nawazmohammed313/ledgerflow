"use client";

import { useCallback, useMemo, useState } from "react";
import DataTable from "@/components/DataTable";
import { ErrorState, Loading, RefreshButton } from "@/components/State";
import StatusBadge from "@/components/StatusBadge";
import { api } from "@/lib/api";
import { useApi } from "@/lib/useApi";

export default function SubscriptionsPage() {
  const [query, setQuery] = useState("");
  const [status, setStatus] = useState("ALL");
  const { data, error, loading, refresh } = useApi(useCallback(() => api.subscriptions(), []));
  const filtered = useMemo(() => {
    const q = query.trim().toLowerCase();
    return (data ?? []).filter(
      (s) =>
        (status === "ALL" || s.status === status) &&
        (q === "" ||
          s.id.toLowerCase().includes(q) ||
          s.customerId.toLowerCase().includes(q) ||
          s.planCode.toLowerCase().includes(q)),
    );
  }, [data, query, status]);

  return (
    <div>
      <div className="flex flex-wrap items-center justify-between gap-3">
        <h1 className="text-2xl font-bold">Subscriptions</h1>
        <RefreshButton onClick={refresh} />
      </div>
      <div className="mt-4 flex flex-wrap gap-3">
        <input
          value={query}
          onChange={(e) => setQuery(e.target.value)}
          placeholder="Search by id, customer, or plan…"
          aria-label="Search subscriptions"
          className="rounded-md border border-slate-600 px-3 py-1.5 text-sm"
        />
        <select
          value={status}
          onChange={(e) => setStatus(e.target.value)}
          aria-label="Filter by status"
          className="rounded-md border border-slate-600 px-3 py-1.5 text-sm"
        >
          {["ALL", "TRIALING", "ACTIVE", "PAST_DUE", "CANCELLED"].map((s) => (
            <option key={s} value={s}>
              {s === "ALL" ? "All statuses" : s}
            </option>
          ))}
        </select>
      </div>
      {loading ? <Loading label="Loading subscriptions…" /> : null}
      {error ? <ErrorState error={error} onRetry={refresh} /> : null}
      {!loading && !error ? (
        <DataTable
          rows={filtered}
          emptyMessage={
            data?.length === 0
              ? "No subscriptions yet — seed the demo data (scripts/seed-demo-data.sql)."
              : "No subscriptions match this search."
          }
          columns={[
            { header: "ID", render: (s) => <span className="font-mono text-xs">{s.id}</span> },
            { header: "Customer", render: (s) => s.customerId },
            { header: "Plan", render: (s) => s.planCode },
            { header: "Status", render: (s) => <StatusBadge status={s.status} /> },
            { header: "Qty", render: (s) => String(s.quantity) },
            { header: "Period end", render: (s) => s.currentPeriodEnd },
          ]}
        />
      ) : null}
    </div>
  );
}
