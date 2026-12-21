import { requireOwnerPage } from "@/lib/server/owner";
import { UnlockProvider } from "@/lib/client/unlock";
import { AppNav } from "./nav";

export const dynamic = "force-dynamic";

export default async function AppLayout({ children }: { children: React.ReactNode }) {
  await requireOwnerPage();
  return (
    <UnlockProvider>
      <AppNav />
      <main className="mx-auto w-full max-w-3xl px-4 pb-28 pt-6 sm:px-6 sm:pb-12">{children}</main>
    </UnlockProvider>
  );
}
