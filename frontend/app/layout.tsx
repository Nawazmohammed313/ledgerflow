import type { Metadata } from "next";
import AuthBanner from "@/components/AuthBanner";
import Nav from "@/components/Nav";
import "./globals.css";

export const metadata: Metadata = {
  title: "LedgerFlow Dashboard",
  description: "Subscription billing + payment reconciliation — synthetic demo data",
};

export default function RootLayout({ children }: { children: React.ReactNode }) {
  return (
    <html lang="en">
      <body className="bg-slate-950 text-slate-100">
        <AuthBanner />
        <Nav />
        <main className="mx-auto w-full min-w-0 max-w-6xl px-4 py-6">{children}</main>
        <footer className="mx-auto w-full min-w-0 max-w-6xl px-4 pb-6 text-xs text-slate-500">
          Synthetic demo data only — no real customers. API base:{" "}
          <code className="break-all">
            {process.env.NEXT_PUBLIC_API_BASE_URL ?? "http://localhost:8080"}
          </code>
        </footer>
      </body>
    </html>
  );
}
