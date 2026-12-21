"use client";

import { useState } from "react";
import { useUnlock } from "@/lib/client/unlock";
import { btnPrimary, btnSecondary, Card, input } from "./ui";

export function UnlockForm({ compact = false, onDone }: { compact?: boolean; onDone?: () => void }) {
  const { unlock } = useUnlock();
  const [passphrase, setPassphrase] = useState("");
  const [busy, setBusy] = useState(false);
  const [err, setErr] = useState<string | null>(null);

  async function submit(e: React.FormEvent) {
    e.preventDefault();
    setBusy(true);
    setErr(null);
    try {
      await unlock(passphrase);
      setPassphrase("");
      onDone?.();
    } catch (e2) {
      setErr(e2 instanceof Error ? e2.message : "Could not unlock.");
    } finally {
      setBusy(false);
    }
  }

  return (
    <form onSubmit={submit} className="space-y-3">
      {!compact ? (
        <p className="text-sm text-muted">
          Transcripts are encrypted. Enter your encryption passphrase to read them in this browser. The passphrase is
          never sent to the server.
        </p>
      ) : null}
      <input
        type="password"
        className={input}
        placeholder="Encryption passphrase"
        autoComplete="off"
        value={passphrase}
        onChange={(e) => setPassphrase(e.target.value)}
        autoFocus={compact}
      />
      {err ? <p className="text-sm text-danger">{err}</p> : null}
      <button type="submit" className={`${btnPrimary} w-full`} disabled={busy || !passphrase}>
        {busy ? "Unlocking…" : "Unlock"}
      </button>
    </form>
  );
}

/** Renders children only when the user key is open; otherwise an unlock form. */
export function UnlockGate({ children }: { children: React.ReactNode }) {
  const { ready, unlocked } = useUnlock();
  if (!ready) return <div className="py-10 text-center text-sm text-muted">Loading…</div>;
  if (unlocked) return <>{children}</>;
  return (
    <Card className="mx-auto max-w-md">
      <h2 className="mb-2 font-semibold">Unlock to read</h2>
      <UnlockForm />
    </Card>
  );
}

export function UnlockButton() {
  const [open, setOpen] = useState(false);
  return (
    <div className="relative">
      <button onClick={() => setOpen((o) => !o)} className="rounded-md border border-line px-2.5 py-1.5 text-sm hover:bg-surface-2">
        <span aria-hidden className="mr-1.5 inline-block size-2 rounded-full border border-muted align-middle" />
        Unlock
      </button>
      {open ? (
        <div className="absolute right-0 top-11 w-72 rounded-xl border border-line bg-surface p-4 shadow-lg">
          <UnlockForm compact onDone={() => setOpen(false)} />
          <button className={`${btnSecondary} mt-2 w-full`} onClick={() => setOpen(false)}>
            Cancel
          </button>
        </div>
      ) : null}
    </div>
  );
}
