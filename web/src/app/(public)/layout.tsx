export default function PublicLayout({ children }: { children: React.ReactNode }) {
  return (
    <main className="mx-auto flex min-h-dvh w-full max-w-md flex-col justify-center px-5 py-10">
      <div className="mb-8 text-center">
        <div className="text-lg font-semibold tracking-tight">Attune</div>
        <div className="text-sm text-muted">Private conversation notes</div>
      </div>
      {children}
    </main>
  );
}
