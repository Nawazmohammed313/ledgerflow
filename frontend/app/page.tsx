"use client";

import { useCallback } from "react";
import BarChart from "@/components/BarChart";
import { EmptyState, ErrorState, Loading, RefreshButton } from "@/components/State";
import StatCard from "@/components/StatCard";
import { api } from "@/lib/api";
import { countBy, formatCents } from "@/lib/types";
import { useApi } from "@/lib/useApi";

/**
 * Billing overview. Fetches the dashboard summary plus the subscription
 * and invoice lists (for the charts) from the Java API, refreshes every
 * 60 seconds, and shows loading / error / empty states instead of
 * failing silently. DLQ depth is NOT shown: no v0.1 endpoint exposes
 * it — the dead-letter topic is `metering.usage.dlq` (see docs/runbooks.md).
 */
export default function DashboardPage() {
  const fetchAll = useCallback(async () => {
    const [summary, subs, invoices] = await Promise.all([
      api.dashboard(),
      api.subscriptions(),
      api.invoices(),
    ]);
    return { summary, subs, invoices };
  }, []);
  const { data, error, loading, refresh } = useApi(fetchAll, [], 60_000);

  if (loading && !data) return <Loading label="Loading billing overview…" />;
  if (error && !data) return <ErrorState error={error} onRetry={refresh} />;
  if (!data) return <EmptyState message="No dashboard data returned by the API." />;

  const { summary, subs, invoices } = data;
  const matchRatePct = `${(summary.matchRate * 100).toFixed(1)}%`;
  return (
    <div>
      {/* Gradient hero, following the Figma Creative Edition dashboard
          frame ("Billing, reconciled to the cent."). The page polls the
          API every 60 seconds; the "Live · Demo" badge echoes the Figma
          frame, and the data stays labelled synthetic demo data. */}
      <div className="hero-gradient -mx-4 -mt-6 rounded-b-2xl px-4 py-8 sm:px-6">
        <div className="flex flex-wrap items-start justify-between gap-3">
          <div>
            <p className="text-xs font-semibold uppercase tracking-widest text-white/70">
              LedgerFlow · Event-driven billing
            </p>
            <h1 className="mt-2 text-2xl font-bold text-white sm:text-3xl">
              Billing, reconciled to the cent.
            </h1>
            <p className="mt-2 text-sm text-white/80">
              Synthetic demo data only. Latency: not measured yet (target p99: 300 ms).
            </p>
          </div>
          <div className="flex items-center gap-3">
            <span className="rounded-full bg-slate-950/60 px-3 py-1 text-xs font-semibold text-emerald-300">
              ● Live · Demo
            </span>
            <RefreshButton onClick={refresh} />
          </div>
        </div>
      </div>
      {error ? (
        <p className="mt-3 text-sm text-amber-300">
          Showing last good data — refresh failed: {error.message}
        </p>
      ) : null}
      <div className="mt-6 grid grid-cols-1 gap-4 sm:grid-cols-2 lg:grid-cols-5">
        <StatCard
          label="Active subscriptions"
          value={String(summary.activeSubscriptions)}
          accent="bg-violet-400"
        />
        <StatCard
          label="MRR"
          value={formatCents(summary.mrrCents)}
          hint="Active subscriptions only"
          accent="bg-teal-400"
        />
        <StatCard label="Open invoices" value={String(summary.openInvoices)} accent="bg-sky-400" />
        <StatCard
          label="Reconciliation match rate"
          value={matchRatePct}
          hint="Exact + heuristic matches"
          accent="bg-amber-400"
        />
        <StatCard
          label="p99 latency"
          value={
            summary.p99LatencyMs == null ? "Not measured" : `${summary.p99LatencyMs.toFixed(0)} ms`
          }
          hint="Target: 300 ms — see docs/load-test-results.md"
          accent="bg-teal-400"
        />
      </div>
      {summary.exceptionCount > 0 ? (
        <p className="mt-6 rounded-lg border border-red-800/60 bg-red-950/50 p-4 text-sm text-red-200">
          {summary.exceptionCount} transaction(s) need review in the{" "}
          <a href="/exceptions" className="underline">
            exceptions queue
          </a>
          .
        </p>
      ) : (
        <p className="mt-6 rounded-lg border border-emerald-800/60 bg-emerald-950/50 p-4 text-sm text-emerald-200">
          Reconciliation queue is clear — no open exceptions.
        </p>
      )}
      <div className="mt-6 grid gap-4 lg:grid-cols-2">
        <div className="min-w-0 rounded-lg border border-slate-700/60 bg-slate-800 p-4">
          <BarChart title="Subscriptions by status" data={countBy(subs, (s) => s.status)} />
        </div>
        <div className="min-w-0 rounded-lg border border-slate-700/60 bg-slate-800 p-4">
          <BarChart title="Invoices by status" data={countBy(invoices, (i) => i.status)} />
        </div>
      </div>
      <p className="mt-4 text-xs text-slate-500">
        DLQ depth is not exposed by the v0.1 API, so it is not charted here. Failed metering events
        go to the Kafka dead-letter topic; see <code>docs/runbooks.md</code> for the replay
        procedure.
      </p>
    </div>
  );
}
