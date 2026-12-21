"use client";

import QRCode from "qrcode";
import { useState } from "react";
import { createDeviceAction, type PairingPayload } from "@/app/actions";
import { CopyButton } from "@/components/copy-button";
import { btnPrimary, btnSecondary, input, Notice } from "@/components/ui";

export function NewDevice({ disabled }: { disabled: boolean }) {
  const [name, setName] = useState("");
  const [busy, setBusy] = useState(false);
  const [err, setErr] = useState<string | null>(null);
  const [payload, setPayload] = useState<PairingPayload | null>(null);
  const [qr, setQr] = useState<string | null>(null);

  async function create(e: React.FormEvent) {
    e.preventDefault();
    setBusy(true);
    setErr(null);
    const res = await createDeviceAction(name);
    setBusy(false);
    if (!res.ok) return setErr(res.error);
    setPayload(res.data);
    setQr(await QRCode.toDataURL(JSON.stringify(res.data), { errorCorrectionLevel: "M", margin: 2, width: 320 }));
  }

  if (payload) {
    const text = JSON.stringify(payload, null, 2);
    return (
      <div className="space-y-4">
        <Notice>
          Scan this now. The device token is shown only once; closing this panel hides it for good. Anyone with this code can
          upload to your account until you revoke the device.
        </Notice>
        {qr ? (
          // eslint-disable-next-line @next/next/no-img-element
          <img src={qr} alt="Pairing QR code" className="mx-auto w-full max-w-[320px] rounded-lg bg-white p-2" />
        ) : null}
        <div>
          <div className="mb-1 flex items-center justify-between">
            <span className="text-sm font-medium">Pairing JSON</span>
            <CopyButton text={JSON.stringify(payload)} className={btnSecondary} label="Copy" />
          </div>
          <pre className="max-h-64 overflow-auto rounded-md bg-surface-2 p-3 font-mono text-xs">{text}</pre>
        </div>
        <button
          className={`${btnSecondary} w-full`}
          onClick={() => {
            setPayload(null);
            setQr(null);
            setName("");
          }}
        >
          Done
        </button>
      </div>
    );
  }

  return (
    <form onSubmit={create} className="space-y-3">
      <div className="flex gap-2">
        <label htmlFor="device-name" className="sr-only">
          Device name
        </label>
        <input
          id="device-name"
          className={input}
          placeholder="Device name, e.g. Pixel 9"
          value={name}
          maxLength={100}
          onChange={(e) => setName(e.target.value)}
          disabled={disabled}
        />
        <button className={`${btnPrimary} shrink-0`} disabled={disabled || busy}>
          {busy ? "Creating…" : "Create"}
        </button>
      </div>
      {err ? <p className="text-sm text-danger">{err}</p> : null}
    </form>
  );
}
