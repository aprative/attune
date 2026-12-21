"use client";

import { useTransition } from "react";
import { revokeDeviceAction } from "@/app/actions";
import { btnDanger } from "@/components/ui";

export function RevokeButton({ deviceId, name }: { deviceId: string; name: string }) {
  const [pending, start] = useTransition();
  return (
    <button
      className={btnDanger}
      disabled={pending}
      onClick={() => {
        if (confirm(`Revoke "${name}"? It will no longer be able to upload. Re-pairing creates a new device.`)) {
          start(() => revokeDeviceAction(deviceId));
        }
      }}
    >
      {pending ? "Revoking…" : "Revoke"}
    </button>
  );
}
