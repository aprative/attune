import { redirect } from "next/navigation";
import { isOwnerSession, ownerExists } from "@/lib/server/owner";
import { LoginForm } from "./login-form";

export const dynamic = "force-dynamic";

export default async function LoginPage() {
  if (!(await ownerExists())) redirect("/setup");
  if (await isOwnerSession()) redirect("/");
  return <LoginForm />;
}
