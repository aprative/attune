"use client";

import Link from "next/link";
import { usePathname } from "next/navigation";
import { useUnlock } from "@/lib/client/unlock";
import { UnlockButton } from "@/components/unlock-gate";

const LINKS = [
  { href: "/", label: "Today", match: (p: string) => p === "/" || p.startsWith("/c/") },
  { href: "/days", label: "Days", match: (p: string) => p.startsWith("/days") },
  { href: "/search", label: "Search", match: (p: string) => p.startsWith("/search") },
  { href: "/people", label: "People", match: (p: string) => p.startsWith("/people") },
  { href: "/devices", label: "Devices", match: (p: string) => p.startsWith("/devices") },
  { href: "/settings", label: "Settings", match: (p: string) => p.startsWith("/settings") },
];

export function AppNav() {
  const path = usePathname();
  const { unlocked, lock, ready } = useUnlock();

  return (
    <>
      <header className="sticky top-0 z-20 border-b border-line bg-bg/90 backdrop-blur">
        <div className="mx-auto flex h-14 w-full max-w-3xl items-center justify-between gap-4 px-4 sm:px-6">
          <Link href="/" className="font-semibold tracking-tight">
            Attune
          </Link>
          <nav className="hidden gap-1 sm:flex" aria-label="Main">
            {LINKS.map((l) => (
              <Link
                key={l.href}
                href={l.href}
                className={`rounded-md px-2.5 py-1.5 text-sm ${l.match(path) ? "bg-surface-2 font-medium text-ink" : "text-muted hover:text-ink"}`}
              >
                {l.label}
              </Link>
            ))}
          </nav>
          {ready ? (
            unlocked ? (
              <button onClick={lock} className="rounded-md border border-line px-2.5 py-1.5 text-sm hover:bg-surface-2" title="Forget the decryption key in this tab">
                <span aria-hidden className="mr-1.5 inline-block size-2 rounded-full bg-accent align-middle" />
                Lock
              </button>
            ) : (
              <UnlockButton />
            )
          ) : (
            <span className="w-16" />
          )}
        </div>
      </header>

      {/* Bottom tab bar on phones */}
      <nav
        aria-label="Main"
        className="fixed inset-x-0 bottom-0 z-20 grid grid-cols-6 border-t border-line bg-surface pb-[env(safe-area-inset-bottom)] sm:hidden"
      >
        {LINKS.map((l) => (
          <Link
            key={l.href}
            href={l.href}
            className={`py-3 text-center text-[11px] ${l.match(path) ? "font-semibold text-accent" : "text-muted"}`}
          >
            {l.label}
          </Link>
        ))}
      </nav>
    </>
  );
}
