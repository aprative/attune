"use client";

import { createContext, useCallback, useContext, useEffect, useMemo, useState } from "react";
import type { EnvelopeWithCt, UserKeyRecord } from "@/lib/crypto/envelope";

// The opened user secret key lives only in this tab: React state plus sessionStorage
// (cleared when the tab closes or on Lock). It is never sent to the server.
const STORAGE_KEY = "attune.userKey";

interface Keys {
  publicKey: Uint8Array;
  secretKey: Uint8Array;
}

interface UnlockState {
  ready: boolean;
  unlocked: boolean;
  unlock: (passphrase: string) => Promise<void>;
  remember: (keys: Keys) => Promise<void>;
  lock: () => void;
  decryptJson: <T>(envelope: EnvelopeWithCt, aad: string) => Promise<T>;
}

const Ctx = createContext<UnlockState | null>(null);

const crypto = () => import("@/lib/crypto/envelope");

export function UnlockProvider({ children }: { children: React.ReactNode }) {
  const [keys, setKeys] = useState<Keys | null>(null);
  const [ready, setReady] = useState(false);

  useEffect(() => {
    let cancelled = false;
    (async () => {
      try {
        const stored = sessionStorage.getItem(STORAGE_KEY);
        if (stored) {
          const { pk, sk } = JSON.parse(stored) as { pk: string; sk: string };
          const c = await crypto();
          const s = await c.getSodium();
          if (!cancelled) setKeys({ publicKey: c.b64decode(s, pk), secretKey: c.b64decode(s, sk) });
        }
      } catch {
        sessionStorage.removeItem(STORAGE_KEY);
      } finally {
        if (!cancelled) setReady(true);
      }
    })();
    return () => {
      cancelled = true;
    };
  }, []);

  const remember = useCallback(async (k: Keys) => {
    const c = await crypto();
    const s = await c.getSodium();
    sessionStorage.setItem(STORAGE_KEY, JSON.stringify({ pk: c.b64encode(s, k.publicKey), sk: c.b64encode(s, k.secretKey) }));
    setKeys(k);
  }, []);

  const unlock = useCallback(
    async (passphrase: string) => {
      const res = await fetch("/api/owner/user-key", { cache: "no-store" });
      if (res.status === 401) throw new Error("Your session ended. Sign in again.");
      if (!res.ok) throw new Error("Could not load your key record.");
      const record = (await res.json()) as UserKeyRecord;
      const c = await crypto();
      await remember(await c.openUserKey(record, passphrase));
    },
    [remember],
  );

  const lock = useCallback(() => {
    sessionStorage.removeItem(STORAGE_KEY);
    setKeys((k) => {
      k?.secretKey.fill(0);
      return null;
    });
  }, []);

  const decryptJson = useCallback(
    async <T,>(envelope: EnvelopeWithCt, aad: string): Promise<T> => {
      if (!keys) throw new Error("Locked");
      const c = await crypto();
      return c.openJson<T>(envelope, aad, "user", keys.publicKey, keys.secretKey);
    },
    [keys],
  );

  const value = useMemo(
    () => ({ ready, unlocked: !!keys, unlock, remember, lock, decryptJson }),
    [ready, keys, unlock, remember, lock, decryptJson],
  );
  return <Ctx.Provider value={value}>{children}</Ctx.Provider>;
}

export function useUnlock(): UnlockState {
  const v = useContext(Ctx);
  if (!v) throw new Error("useUnlock must be used inside UnlockProvider");
  return v;
}

export function clearStoredKey() {
  try {
    sessionStorage.removeItem(STORAGE_KEY);
  } catch {
    // sessionStorage unavailable; nothing stored.
  }
}
