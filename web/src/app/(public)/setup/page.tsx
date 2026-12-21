import { redirect } from "next/navigation";
import { ownerExists } from "@/lib/server/owner";
import { SetupForm } from "./setup-form";

export const dynamic = "force-dynamic";

export default async function SetupPage() {
  if (await ownerExists()) redirect("/login");
  return <SetupForm needsCode={!!process.env.SETUP_CODE} />;
}
