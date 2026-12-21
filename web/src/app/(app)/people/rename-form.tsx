"use client";

import { useState, useTransition } from "react";
import { renamePersonAction } from "@/app/actions";
import { btnSecondary, input } from "@/components/ui";

export function RenameForm({ personId, current, placeholder }: { personId: string; current: string; placeholder: string }) {
  const [value, setValue] = useState(current);
  const [saved, setSaved] = useState(false);
  const [pending, start] = useTransition();
  return (
    <form
      className="flex gap-2"
      onSubmit={(e) => {
        e.preventDefault();
        start(async () => {
          await renamePersonAction(personId, value);
          setSaved(true);
          setTimeout(() => setSaved(false), 1500);
        });
      }}
    >
      <label className="sr-only" htmlFor={`name-${personId}`}>
        Display name
      </label>
      <input
        id={`name-${personId}`}
        className={input}
        value={value}
        placeholder={`Display name (${placeholder})`}
        maxLength={100}
        onChange={(e) => setValue(e.target.value)}
      />
      <button className={btnSecondary} disabled={pending || value === current}>
        {pending ? "Saving…" : saved ? "Saved" : "Rename"}
      </button>
    </form>
  );
}
