import { PageHeader } from "@/components/ui";
import { UnlockGate } from "@/components/unlock-gate";
import { ownerTimeZone } from "@/lib/server/owner";
import { speakerNames } from "@/lib/server/queries";
import { SearchView } from "./search-view";

export default async function SearchPage() {
  const [tz, names] = await Promise.all([ownerTimeZone(), speakerNames()]);
  return (
    <>
      <PageHeader title="Search" sub="Last 30 days. Transcripts are decrypted and searched in this browser only." />
      <UnlockGate>
        <SearchView timeZone={tz} names={names} />
      </UnlockGate>
    </>
  );
}
