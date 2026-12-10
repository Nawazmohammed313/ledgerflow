"use client";

import { useEffect, useState } from "react";
import Link from "next/link";
import { getClaims, getRoles, getTenantId, getUsername, isExpired, logout } from "@/lib/auth";

/**
 * Signed-in state, from the JWT in sessionStorage. The banner shows
 * who is signed in (user, tenant, roles) and offers sign-out — which
 * revokes the session server-side, not just locally. When nobody is
 * signed in it says so and links to /login; API calls without a token
 * are 401, so the banner is the honest state, not decoration.
 */
export default function AuthBanner() {
  const [tenantId, setTenantId] = useState<string | null>(null);
  const [username, setUsername] = useState<string | null>(null);
  const [roles, setRoles] = useState<string[]>([]);
  const [expired, setExpired] = useState(false);

  useEffect(() => {
    setTenantId(getTenantId());
    setUsername(getUsername());
    setRoles(getRoles());
    setExpired(isExpired());
    // Keep the claims in sync if another tab signs in/out.
    const onStorage = () => {
      setTenantId(getTenantId());
      setUsername(getUsername());
      setRoles(getRoles());
      setExpired(isExpired());
    };
    window.addEventListener("storage", onStorage);
    return () => window.removeEventListener("storage", onStorage);
  }, []);

  return (
    <div className="border-b border-indigo-800/60 bg-indigo-950/50">
      <div className="mx-auto flex max-w-6xl flex-wrap items-center gap-2 px-4 py-2 text-xs">
        {tenantId ? (
          <>
            <span className="font-medium text-indigo-100">
              Signed in as {username ?? "unknown"} · Tenant: {tenantId}
            </span>
            <span className="text-indigo-300">
              Roles: {roles.length > 0 ? roles.join(", ") : "none in token"}
            </span>
            {expired ? (
              <span className="font-medium text-red-300">Token expired — sign in again.</span>
            ) : null}
            <Link
              href="/login"
              className="rounded-md border border-indigo-700 bg-slate-800 px-2 py-1 hover:bg-indigo-900/50"
            >
              Switch user / MFA setup
            </Link>
            <button
              onClick={async () => {
                await logout();
                window.location.href = "/login";
              }}
              className="rounded-md border border-indigo-700 bg-slate-800 px-2 py-1 hover:bg-indigo-900/50"
            >
              Sign out
            </button>
          </>
        ) : (
          <>
            <span className="text-indigo-100">
              Not signed in — the API needs a Bearer token (demo issuer, local only).
            </span>
            <Link
              href="/login"
              className="rounded-md bg-indigo-600 px-2 py-1 font-medium text-white hover:bg-indigo-700"
            >
              Sign in
            </Link>
          </>
        )}
        <span className="text-indigo-400">
          Claims are decoded client-side from your token; the token never leaves this browser except
          as a Bearer token to the API. Demo issuer only — see <code>SECURITY.md</code>.
        </span>
      </div>
    </div>
  );
}

export function useAuthClaims() {
  return getClaims();
}
