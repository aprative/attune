"use client";

import { useRouter } from "next/navigation";
import { useState } from "react";
import { loginAction } from "@/app/actions";
import { btnPrimary, Card, input, label } from "@/components/ui";

export function LoginForm() {
  const router = useRouter();
  const [password, setPassword] = useState("");
  const [busy, setBusy] = useState(false);
  const [err, setErr] = useState<string | null>(null);

  async function submit(e: React.FormEvent) {
    e.preventDefault();
    setBusy(true);
    setErr(null);
    const tz = Intl.DateTimeFormat().resolvedOptions().timeZone;
    const res = await loginAction({ password, tz });
    if (res.ok) {
      router.replace("/");
      router.refresh();
    } else {
      setErr(res.error);
      setBusy(false);
    }
  }

  return (
    <Card>
      <form onSubmit={submit} className="space-y-4">
        <div>
          <label htmlFor="password" className={label}>
            Account password
          </label>
          <input
            id="password"
            type="password"
            autoComplete="current-password"
            className={input}
            value={password}
            onChange={(e) => setPassword(e.target.value)}
            required
            autoFocus
          />
        </div>
        {err ? <p className="text-sm text-danger">{err}</p> : null}
        <button type="submit" className={`${btnPrimary} w-full`} disabled={busy || !password}>
          {busy ? "Signing in…" : "Sign in"}
        </button>
      </form>
    </Card>
  );
}
