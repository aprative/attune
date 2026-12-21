import { desc } from "drizzle-orm";
import { getDb } from "@/db";
import { devices, processorKey } from "@/db/schema";
import { Card, Empty, Notice, PageHeader, SectionTitle } from "@/components/ui";
import { ownerTimeZone } from "@/lib/server/owner";
import { formatDateTime } from "@/lib/time";
import { NewDevice } from "./new-device";
import { RevokeButton } from "./revoke-button";

export default async function DevicesPage() {
  const db = getDb();
  const [rows, [pk], tz] = await Promise.all([
    db.select().from(devices).orderBy(desc(devices.createdAt)),
    db.select().from(processorKey).limit(1),
    ownerTimeZone(),
  ]);

  return (
    <>
      <PageHeader title="Devices" sub="Phones that can upload encrypted clips." />

      <Card className="mb-6">
        <SectionTitle>Processor key</SectionTitle>
        {pk ? (
          <>
            <p className="text-sm text-muted">Fingerprint (check against the enclave&rsquo;s attested key with verify_key.py):</p>
            <code className="mt-1 block break-all rounded-md bg-surface-2 px-3 py-2 font-mono text-sm">{pk.fingerprint}</code>
            <p className="mt-2 text-xs text-muted">Registered {formatDateTime(pk.registeredAt, tz)}</p>
          </>
        ) : (
          <Notice>Processor not registered yet. Run processing once (Settings → Sync now) so the processor can post its key, then pair a phone.</Notice>
        )}
      </Card>

      <Card className="mb-6">
        <SectionTitle>Pair a phone</SectionTitle>
        <NewDevice disabled={!pk} />
      </Card>

      <SectionTitle>Paired devices</SectionTitle>
      {rows.length === 0 ? (
        <Empty>No devices yet.</Empty>
      ) : (
        <ul className="divide-y divide-line rounded-xl border border-line bg-surface">
          {rows.map((d) => (
            <li key={d.id} className="flex flex-wrap items-center justify-between gap-3 px-4 py-3">
              <div className="min-w-0">
                <div className={`font-medium ${d.revokedAt ? "text-muted line-through" : ""}`}>{d.name}</div>
                <div className="text-xs text-muted">
                  Added {formatDateTime(d.createdAt, tz)}
                  {d.lastSeenAt ? ` · Last seen ${formatDateTime(d.lastSeenAt, tz)}` : " · Never connected"}
                  {d.revokedAt ? ` · Revoked ${formatDateTime(d.revokedAt, tz)}` : ""}
                </div>
              </div>
              {!d.revokedAt ? <RevokeButton deviceId={d.id} name={d.name} /> : null}
            </li>
          ))}
        </ul>
      )}
    </>
  );
}
