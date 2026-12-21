"use client";

import { useRouter } from "next/navigation";
import { useState } from "react";
import { setupAction } from "@/app/actions";
import { btnPrimary, Card, input, label, Notice } from "@/components/ui";
import { UnlockProvider, useUnlock } from "@/lib/client/unlock";

export function SetupForm({ needsCode }: { needsCode: boolean }) {
  return (
    <UnlockProvider>
      <SetupInner needsCode={needsCode} />
    </UnlockProvider>
  );
}

function SetupInner({ needsCode }: { needsCode: boolean }) {
  const router = useRouter();
  const { remember } = useUnlock();
  const [f, setF] = useState({ code: "", password: "", password2: "", passphrase: "", passphrase2: "", ack: false });
  const [busy, setBusy] = useState<string | null>(null);
  const [err, setErr] = useState<string | null>(null);
  const set = (k: keyof typeof f) => (e: React.ChangeEvent<HTMLInputElement>) =>
    setF({ ...f, [k]: e.target.type === "checkbox" ? e.target.checked : e.target.value });

  function problem(): string | null {
    if (f.password.length < 10) return "The account password needs at least 10 characters.";
    if (f.password !== f.password2) return "The two account passwords do not match.";
    if (f.passphrase.length < 12) return "The encryption passphrase needs at least 12 characters.";
    if (f.passphrase !== f.passphrase2) return "The two encryption passphrases do not match.";
    if (f.passphrase === f.password) return "Use a different passphrase from your account password.";
    if (!f.ack) return "Please confirm you have saved the passphrase.";
    return null;
  }

  async function submit(e: React.FormEvent) {
    e.preventDefault();
    const p = problem();
    if (p) return setErr(p);
    setErr(null);
    try {
      setBusy("Creating your encryption key…");
      const { createUserKey } = await import("@/lib/crypto/envelope");
      const { record, publicKey, secretKey } = await createUserKey(f.passphrase);
      setBusy("Saving…");
      const res = await setupAction({
        password: f.password,
        setupCode: needsCode ? f.code : undefined,
        userKeyRecord: { ...record, opslimit: 3, memlimit: 67108864 },
        tz: Intl.DateTimeFormat().resolvedOptions().timeZone,
      });
      if (!res.ok) {
        setErr(res.error);
        setBusy(null);
        return;
      }
      await remember({ publicKey, secretKey });
      router.replace("/devices");
      router.refresh();
    } catch (e2) {
      setErr(e2 instanceof Error ? e2.message : "Setup failed.");
      setBusy(null);
    }
  }

  return (
    <Card>
      <h1 className="mb-1 text-xl font-semibold">Set up Attune</h1>
      <p className="mb-5 text-sm text-muted">This runs once. You are the only account.</p>
      <form onSubmit={submit} className="space-y-5">
        {needsCode ? (
          <div>
            <label htmlFor="code" className={label}>
              Setup code
            </label>
            <input id="code" className={input} value={f.code} onChange={set("code")} autoComplete="off" required />
            <p className="mt-1 text-xs text-muted">The SETUP_CODE value from your Vercel environment variables.</p>
          </div>
        ) : null}

        <fieldset className="space-y-3">
          <legend className="mb-1 text-sm font-semibold">Account password</legend>
          <p className="text-xs text-muted">Signs you in to this dashboard.</p>
          <input type="password" className={input} placeholder="Password (10+ characters)" autoComplete="new-password" value={f.password} onChange={set("password")} />
          <input type="password" className={input} placeholder="Repeat password" autoComplete="new-password" value={f.password2} onChange={set("password2")} />
        </fieldset>

        <fieldset className="space-y-3">
          <legend className="mb-1 text-sm font-semibold">Encryption passphrase</legend>
          <p className="text-xs text-muted">
            Opens your transcripts in this browser. It never leaves your device and is not stored anywhere.
          </p>
          <input type="password" className={input} placeholder="Passphrase (12+ characters)" autoComplete="off" value={f.passphrase} onChange={set("passphrase")} />
          <input type="password" className={input} placeholder="Repeat passphrase" autoComplete="off" value={f.passphrase2} onChange={set("passphrase2")} />
          <Notice>
            <strong>If you lose this passphrase, your transcripts cannot be recovered.</strong> Nobody, including whoever
            runs the servers, can reset it. Write it down or store it in a password manager before continuing.
          </Notice>
          <label className="flex items-start gap-3 text-sm">
            <input type="checkbox" className="mt-1 size-4 accent-[var(--accent)]" checked={f.ack} onChange={set("ack")} />
            <span>I have saved my encryption passphrase somewhere safe.</span>
          </label>
        </fieldset>

        {err ? <p className="text-sm text-danger">{err}</p> : null}
        <button type="submit" className={`${btnPrimary} w-full`} disabled={!!busy}>
          {busy ?? "Create account"}
        </button>
      </form>
    </Card>
  );
}
