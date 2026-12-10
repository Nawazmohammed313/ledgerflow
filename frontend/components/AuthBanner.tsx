"use client";

// TEMPORARY (demo): sign-in is removed - this banner is disabled so nothing forces a user to /login.
// The original AuthBanner (signed-in state from the JWT in sessionStorage, sign-out, MFA links) is in git history;
// restore it and the <AuthBanner /> usage in app/layout.tsx to re-add auth.
export default function AuthBanner() {
  return null;
}
