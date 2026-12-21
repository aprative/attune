import { asc } from "drizzle-orm";
import { getDb } from "@/db";
import { voiceprints } from "@/db/schema";
import { Empty, PageHeader } from "@/components/ui";
import { ownerTimeZone } from "@/lib/server/owner";
import { formatDateTime } from "@/lib/time";
import { RenameForm } from "./rename-form";

export default async function PeoplePage() {
  const [rows, tz] = await Promise.all([
    getDb().select().from(voiceprints).orderBy(asc(voiceprints.createdAt)),
    ownerTimeZone(),
  ]);
  return (
    <>
      <PageHeader title="People" sub="Enrolled voices. Display names are stored unencrypted; voiceprints are encrypted." />
      {rows.length === 0 ? (
        <Empty>No voices enrolled yet. Record an enrollment clip on the phone, starting with your own (&ldquo;me&rdquo;).</Empty>
      ) : (
        <ul className="space-y-3">
          {rows.map((v) => (
            <li key={v.id} className="rounded-xl border border-line bg-surface p-4">
              <div className="mb-3 flex flex-wrap items-baseline justify-between gap-2">
                <div>
                  <div className="font-medium">{v.displayName || (v.label === "me" ? "Me" : v.label)}</div>
                  <div className="text-xs text-muted">
                    Label: {v.label} · Enrolled {formatDateTime(v.createdAt, tz)}
                  </div>
                </div>
                <code className="text-[11px] text-muted">{v.label === "me" ? "me" : `person:${v.id.slice(0, 8)}…`}</code>
              </div>
              <RenameForm personId={v.id} current={v.displayName ?? ""} placeholder={v.label === "me" ? "Me" : v.label} />
            </li>
          ))}
        </ul>
      )}
    </>
  );
}
