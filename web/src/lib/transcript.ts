import type { TranscriptSpeaker } from "./speakers";

// Transcript plaintext per docs/CONTRACTS.md. `excluded` is read if present (optional, not in v1 contract).
export interface TranscriptSegment {
  speakerKey: string;
  startMs: number;
  endMs: number;
  text: string;
  words?: { w: string; s: number; e: number }[];
  excluded?: boolean;
}

export interface Transcript {
  v: 1;
  conversationId: string;
  startedAt?: string;
  endedAt?: string;
  speakers?: Record<string, TranscriptSpeaker>;
  segments: TranscriptSegment[];
}

export function isExcluded(t: Transcript, seg: TranscriptSegment): boolean {
  return seg.excluded === true || t.speakers?.[seg.speakerKey]?.excluded === true;
}
