// Speaker keys: "me" | "person:<personId>" | "unknown:<n>" (docs/CONTRACTS.md).

export type NameMap = Record<string, string>; // speakerKey -> display name

export interface TranscriptSpeaker {
  displayName?: string;
  excluded?: boolean;
}

export function speakerName(key: string, names: NameMap, fromTranscript?: Record<string, TranscriptSpeaker>): string {
  if (names[key]) return names[key];
  const t = fromTranscript?.[key]?.displayName;
  if (t) return t;
  if (key === "me") return "Me";
  if (key.startsWith("unknown:")) return `Unknown ${key.slice(8)}`;
  if (key.startsWith("person:")) return "Unnamed person";
  return key;
}

const PALETTE = ["var(--sp-0)", "var(--sp-1)", "var(--sp-2)", "var(--sp-3)", "var(--sp-4)", "var(--sp-5)"];

export function speakerColor(key: string): string {
  if (key === "me") return "var(--sp-me)";
  if (key.startsWith("unknown:")) return "var(--sp-unknown)";
  let h = 0;
  for (let i = 0; i < key.length; i++) h = (h * 31 + key.charCodeAt(i)) >>> 0;
  return PALETTE[h % PALETTE.length];
}
