/** The app's launcher icon: a charge ring around a lightning bolt. */
export function Logo({ size = 28 }: { size?: number }) {
  return (
    <svg width={size} height={size} viewBox="28 28 52 52" aria-hidden="true">
      <circle cx="54" cy="54" r="24" fill="none" stroke="var(--highest)" strokeWidth="5" />
      <path d="M54 30A24 24 0 1 1 30 54" fill="none" stroke="var(--cyan)" strokeWidth="5" strokeLinecap="round" />
      <path d="M57.5 38 44 56.5h8.5L49.5 70 64 50.5h-8.5z" fill="var(--cyan)" />
    </svg>
  );
}
