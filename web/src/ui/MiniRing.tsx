/** A battery's charge as a small ring, in the colour of what it's doing; a dash when there's no live value. */
export function MiniRing({ soc, color }: { soc: number | null; color: string }) {
  const r = 16;
  const c = 2 * Math.PI * r;
  return (
    <svg width="40" height="40" viewBox="0 0 40 40" aria-hidden="true" style={{ flex: "none" }}>
      <circle cx="20" cy="20" r={r} fill="none" stroke="var(--highest)" strokeWidth="4" />
      {soc !== null && (
        <circle
          cx="20" cy="20" r={r} fill="none" stroke={color} strokeWidth="4" strokeLinecap="round"
          strokeDasharray={`${(c * soc) / 100} ${c}`} transform="rotate(-90 20 20)"
          style={{ transition: "stroke-dasharray 1.2s var(--ease), stroke 0.3s" }}
        />
      )}
      <text x="20" y="24" textAnchor="middle" fontSize="11" fontWeight="600" fill={soc === null ? "var(--text-3)" : "var(--text)"}>
        {soc === null ? "—" : Math.round(soc)}
      </text>
    </svg>
  );
}
