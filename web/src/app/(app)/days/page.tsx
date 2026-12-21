import Link from "next/link";
import { Empty, PageHeader } from "@/components/ui";
import { ownerTimeZone } from "@/lib/server/owner";
import { recentDays } from "@/lib/server/queries";
import { formatDayShort, formatDuration } from "@/lib/time";

export default async function DaysPage() {
  const tz = await ownerTimeZone();
  const days = await recentDays(tz, 30);

  return (
    <>
      <PageHeader title="Days" sub="Last 30 days with activity" />
      {days.length === 0 ? (
        <Empty>Nothing recorded yet.</Empty>
      ) : (
        <div className="overflow-hidden rounded-xl border border-line bg-surface">
          <table className="w-full text-sm">
            <thead className="bg-surface-2 text-left text-xs text-muted">
              <tr>
                <th className="px-4 py-2 font-medium">Day</th>
                <th className="px-2 py-2 text-right font-medium">Talks</th>
                <th className="px-2 py-2 text-right font-medium">Speech</th>
                <th className="hidden px-2 py-2 text-right font-medium sm:table-cell">Music dropped</th>
                <th className="hidden px-2 py-2 text-right font-medium sm:table-cell">Singing</th>
                <th className="px-4 py-2 text-right font-medium">Gaps</th>
              </tr>
            </thead>
            <tbody className="tabular">
              {days.map(({ day, totals }) => (
                <tr key={day} className="border-t border-line">
                  <td className="px-4 py-2.5">
                    <Link href={`/?d=${day}`} className="text-accent underline-offset-4 hover:underline">
                      {formatDayShort(day)}
                    </Link>
                  </td>
                  <td className="px-2 py-2.5 text-right">{totals.conversations}</td>
                  <td className="px-2 py-2.5 text-right">{formatDuration(totals.keptSpeechMs)}</td>
                  <td className="hidden px-2 py-2.5 text-right sm:table-cell">{formatDuration(totals.musicDroppedMs)}</td>
                  <td className="hidden px-2 py-2.5 text-right sm:table-cell">{formatDuration(totals.singingMs)}</td>
                  <td className="px-4 py-2.5 text-right">{formatDuration(totals.gapMs)}</td>
                </tr>
              ))}
            </tbody>
          </table>
        </div>
      )}
    </>
  );
}
