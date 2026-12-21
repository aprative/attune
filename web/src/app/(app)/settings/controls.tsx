"use client";

import { useRouter } from "next/navigation";
import { useState, useTransition } from "react";
import { deleteAllDataAction, logoutAction, resetProcessorKeyAction } from "@/app/actions";
import { btnDanger, btnPrimary, btnSecondary, input } from "@/components/ui";
import { useUnlock } from "@/lib/client/unlock";

export function SyncNow() {
  const router = useRouter();
  const [busy, setBusy] = useState(false);
  const [msg, setMsg] = useState<{ text: string; error?: boolean } | null>(null);

  async function run() {
    setBusy(true);
    setMsg(null);
    try {
      const res = await fetch("/api/sync", { method: "POST" });
      if (res.status === 202) setMsg({ text: "Processing started. Results appear when the run finishes (usually within an hour)." });
      else if (res.status === 429) {
        const { retryAfterSec } = await res.json();
        setMsg({ text: `Already requested recently. Try again in ${Math.ceil(retryAfterSec / 60)} min.`, error: true });
      } else setMsg({ text: "Could not start processing. Check GITHUB_TOKEN and GITHUB_REPO.", error: true });
    } catch {
      setMsg({ text: "Network error.", error: true });
    }
    setBusy(false);
    router.refresh();
  }

  return (
    <div>
      <button className={btnPrimary} onClick={run} disabled={busy}>
        {busy ? "Starting…" : "Sync now"}
      </button>
      {msg ? <p className={`mt-2 text-sm ${msg.error ? "text-danger" : "text-muted"}`}>{msg.text}</p> : null}
    </div>
  );
}

export function ResetProcessorKey() {
  const [pending, start] = useTransition();
  return (
    <button
      className={btnDanger}
      disabled={pending}
      onClick={() => {
        if (confirm("Reset the processor key? Phones keep encrypting to the old key until you pair them again.")) {
          start(() => resetProcessorKeyAction());
        }
      }}
    >
      {pending ? "Resetting…" : "Reset processor key"}
    </button>
  );
}

export function DeleteAllData() {
  const router = useRouter();
  const [open, setOpen] = useState(false);
  const [text, setText] = useState("");
  const [pending, start] = useTransition();
  const [msg, setMsg] = useState<{ text: string; error?: boolean } | null>(null);

  if (!open) {
    return (
      <div>
        <button className={btnDanger} onClick={() => setOpen(true)}>
          Delete all clips and transcripts…
        </button>
        {msg ? <p className={`mt-2 text-sm ${msg.error ? "text-danger" : "text-muted"}`}>{msg.text}</p> : null}
      </div>
    );
  }
  return (
    <div className="space-y-3">
      <label htmlFor="confirm-delete" className="block text-sm">
        Type <strong>DELETE</strong> to confirm. This cannot be undone.
      </label>
      <input id="confirm-delete" className={input} value={text} onChange={(e) => setText(e.target.value)} autoComplete="off" />
      <div className="flex gap-2">
        <button
          className={btnDanger}
          disabled={pending || text !== "DELETE"}
          onClick={() =>
            start(async () => {
              const res = await deleteAllDataAction(text);
              if (res.ok) {
                setMsg({ text: `Deleted ${res.data.clips} clips and ${res.data.conversations} conversations.` });
                setOpen(false);
                setText("");
                router.refresh();
              } else setMsg({ text: res.error, error: true });
            })
          }
        >
          {pending ? "Deleting…" : "Delete everything"}
        </button>
        <button className={btnSecondary} onClick={() => setOpen(false)} disabled={pending}>
          Cancel
        </button>
      </div>
      {msg?.error ? <p className="text-sm text-danger">{msg.text}</p> : null}
    </div>
  );
}

export function SignOut() {
  const router = useRouter();
  const { lock } = useUnlock();
  const [pending, start] = useTransition();
  return (
    <button
      className={btnSecondary}
      disabled={pending}
      onClick={() =>
        start(async () => {
          lock();
          await logoutAction();
          router.replace("/login");
        })
      }
    >
      Sign out
    </button>
  );
}
