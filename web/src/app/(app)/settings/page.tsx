import { count, desc, eq } from "drizzle-orm";
import { getDb } from "@/db";
import { clips, processorKey, syncRequests } from "@/db/schema";
import { Card, PageHeader, SectionTitle } from "@/components/ui";
import { ownerTimeZone } from "@/lib/server/owner";
import { formatDateTime } from "@/lib/time";
import { DeleteAllData, ResetProcessorKey, SignOut, SyncNow } from "./controls";

export default async function SettingsPage() {
  const db = getDb();
  const [[pk], [last], [{ value: pending }], tz] = await Promise.all([
    db.select().from(processorKey).limit(1),
    db.select().from(syncRequests).orderBy(desc(syncRequests.requestedAt)).limit(1),
    db.select({ value: count() }).from(clips).where(eq(clips.status, "pending")),
    ownerTimeZone(),
  ]);

  return (
    <>
      <PageHeader title="Settings" />

      <Card className="mb-4">
        <SectionTitle>Processing</SectionTitle>
        <p className="mb-3 text-sm text-muted">
          {pending} clip{pending === 1 ? "" : "s"} waiting. Processing runs every 3 hours; you can start it now at most once every 10
          minutes.
          {last ? ` Last request: ${formatDateTime(last.requestedAt, tz)} (${last.status}).` : ""}
        </p>
        <SyncNow />
      </Card>

      <Card className="mb-4">
        <SectionTitle>Processor key</SectionTitle>
        {pk ? (
          <>
            <code className="block break-all rounded-md bg-surface-2 px-3 py-2 font-mono text-sm">{pk.fingerprint}</code>
            <p className="mb-3 mt-2 text-xs text-muted">Registered {formatDateTime(pk.registeredAt, tz)}</p>
            <p className="mb-3 text-sm text-muted">
              Reset only if the processor was rebuilt with a new key. After the reset, the next processing run registers its key, and
              every phone must be paired again so it encrypts to the new key.
            </p>
            <ResetProcessorKey />
          </>
        ) : (
          <p className="text-sm text-muted">Processor not registered yet.</p>
        )}
      </Card>

      <Card className="mb-4">
        <SectionTitle>Delete data</SectionTitle>
        <p className="mb-3 text-sm text-muted">
          Permanently deletes every clip (including stored encrypted audio), every conversation and every transcript. Devices,
          people and your keys stay.
        </p>
        <DeleteAllData />
      </Card>

      <Card>
        <SectionTitle>Session</SectionTitle>
        <SignOut />
      </Card>
    </>
  );
}
