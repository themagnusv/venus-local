import { useEffect, useId, useRef, useState, type ReactNode } from "react";
import { percent } from "../format";
import { hasArrived, markArrived, reducedMotion } from "./motion";
import styles from "./ChargeRing.module.css";

const R = 134;
const C = 2 * Math.PI * R;

/**
 * The battery's light ring (DESIGN.md's signature): the charge in the activity colour, the reserve as a
 * tinted, striped zone between notches at 0 and at the reserve, and a small tick travelling the arc
 * the way energy moves.
 */
export function ChargeRing({ soc, color, reserve, flow, children }: { soc: number | null; color: string; reserve: number | null; flow: -1 | 0 | 1; children: ReactNode }) {
  const [shown, setShown] = useState(hasArrived() || reducedMotion() ? (soc ?? 0) : 0);
  const tick = useRef<SVGCircleElement>(null);
  // The tick reads the charge as it goes, so a new status doesn't restart it.
  const span = useRef(0);
  span.current = ((soc ?? 0) / 100) * 2 * Math.PI;

  useEffect(() => {
    // One frame at 0 first, so the arc sweeps up on the first load.
    const id = requestAnimationFrame(() => {
      setShown(soc ?? 0);
      if (soc !== null) markArrived();
    });
    return () => cancelAnimationFrame(id);
  }, [soc]);

  useEffect(() => {
    const el = tick.current;
    if (!el || flow === 0 || reducedMotion()) return;
    const period = 2600;
    const start = performance.now() + 1300;
    let frame = 0;
    const step = (now: number) => {
      const p = (now - start) / period;
      if (p > 0) {
        let f = p % 1;
        if (flow < 0) f = 1 - f;
        const a = f * span.current - Math.PI / 2;
        el.setAttribute("cx", String(150 + Math.cos(a) * R));
        el.setAttribute("cy", String(150 + Math.sin(a) * R));
        el.setAttribute("opacity", (Math.sin(Math.PI * (p % 1)) * 0.95).toFixed(2));
      }
      frame = requestAnimationFrame(step);
    };
    frame = requestAnimationFrame(step);
    return () => {
      cancelAnimationFrame(frame);
      el.setAttribute("opacity", "0");
    };
  }, [flow]);

  const notch = reserve !== null ? (reserve / 100) * 2 * Math.PI - Math.PI / 2 : null;
  const stripes = useId();
  const cut = (a: number) => (
    <line x1={150 + Math.cos(a) * (R - 13)} y1={150 + Math.sin(a) * (R - 13)} x2={150 + Math.cos(a) * (R + 13)} y2={150 + Math.sin(a) * (R + 13)}
      stroke="var(--night)" strokeWidth="3" />
  );

  return (
    <div className={styles.wrap}>
      <svg viewBox="0 0 300 300" aria-hidden="true">
        <defs>
          <pattern id={stripes} width="7" height="7" patternUnits="userSpaceOnUse" patternTransform="rotate(45)">
            <rect width="3" height="7" fill="var(--night)" fillOpacity="0.55" />
          </pattern>
        </defs>
        <circle cx="150" cy="150" r={R} fill="none" stroke="var(--raise)" strokeWidth="16" />
        {reserve !== null && (
          <circle cx="150" cy="150" r={R} fill="none" stroke="var(--amber)" strokeOpacity="0.22" strokeWidth="16"
            strokeDasharray={`${(C * reserve) / 100} ${C}`} transform="rotate(-90 150 150)" />
        )}
        {soc !== null && (
          // The round caps reach 8 past each end of the dash: it is shortened by them, so the arc runs from the 0 mark.
          <circle className={styles.arc} cx="150" cy="150" r={R} fill="none" stroke={color} strokeWidth="16" strokeLinecap="round"
            strokeDasharray={`${Math.max(0.01, (C * shown) / 100 - 16)} ${C}`} strokeDashoffset={-8} transform="rotate(-90 150 150)" />
        )}
        {reserve !== null && (
          // Striped over the charge too: the reserve stays visible under a full ring.
          <circle cx="150" cy="150" r={R} fill="none" stroke={`url(#${stripes})`} strokeWidth="16"
            strokeDasharray={`${(C * reserve) / 100} ${C}`} transform="rotate(-90 150 150)" />
        )}
        {cut(-Math.PI / 2)}
        {notch !== null && (
          <>
            {cut(notch)}
            <text x={150 + Math.cos(notch) * (R + 26)} y={150 + Math.sin(notch) * (R + 26) + 4} fill="var(--text-3)" fontSize="11" textAnchor="middle">
              {percent(reserve!)}
            </text>
          </>
        )}
        <circle ref={tick} r="4.5" fill="var(--text)" opacity="0" cx="150" cy={150 - R} />
      </svg>
      <div className={styles.inside}>{children}</div>
    </div>
  );
}
