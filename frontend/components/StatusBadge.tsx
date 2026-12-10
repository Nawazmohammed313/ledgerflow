const COLORS: Record<string, string> = {
  ACTIVE: "bg-emerald-900/60 text-emerald-200",
  TRIALING: "bg-blue-900/60 text-blue-200",
  PAST_DUE: "bg-amber-900/60 text-amber-200",
  CANCELLED: "bg-slate-700/60 text-slate-200",
  DRAFT: "bg-slate-700/60 text-slate-200",
  OPEN: "bg-blue-900/60 text-blue-200",
  PAID: "bg-emerald-900/60 text-emerald-200",
  VOID: "bg-slate-700/60 text-slate-200",
  MATCHED: "bg-emerald-900/60 text-emerald-200",
  EXCEPTION: "bg-red-900/60 text-red-200",
  PENDING: "bg-amber-900/60 text-amber-200",
  EXACT: "bg-emerald-900/60 text-emerald-200",
  HEURISTIC: "bg-amber-900/60 text-amber-200",
  NONE: "bg-slate-700/60 text-slate-200",
};

export default function StatusBadge({ status }: { status: string }) {
  const color = COLORS[status] ?? "bg-slate-700/60 text-slate-200";
  return (
    <span
      className={`inline-flex whitespace-nowrap rounded-full px-2 py-0.5 text-xs font-medium ${color}`}
    >
      {status}
    </span>
  );
}
