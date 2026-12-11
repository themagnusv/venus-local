import { useLayoutEffect, useRef, useState, type KeyboardEvent, type PointerEvent } from "react";
import { energy, energyTick, text } from "../../format";
import { niceStep } from "./scale";
import styles from "./Charts.module.css";

/** One bar's slot: its label under the axis, the energy above and below, and its title in the readout. */
export interface Slot {
  label: string;
  title: string;
  up: number;
  down: number;
}

interface Props {
  label: string;
  slots: Slot[];
  up: { label: string; color: string };
  down: { label: string; color: string };
  /** Label every nth slot (all for a year, every 6th hour, every 5th day). */
  every: number;
  height?: number;
}

const GUTTER = 64;

/** Energy per hour, day, month or year: above the line what came in, below what went out; a bar hovered reads both. */
export function MirroredBars({ label, slots, up, down, every, height = 220 }: Props) {
  const box = useRef<HTMLDivElement>(null);
  const [width, setWidth] = useState(0);
  const [index, setIndex] = useState<number | null>(null);
  // The readout is spoken only when the keys move it, not under a moving pointer.
  const [spoken, setSpoken] = useState(false);

  useLayoutEffect(() => {
    const el = box.current;
    if (!el) return;
    const observer = new ResizeObserver(([entry]) => setWidth(Math.round(entry!.contentRect.width)));
    observer.observe(el);
    return () => observer.disconnect();
  }, []);

  const W = Math.max(0, width - GUTTER);
  const maxUp = Math.max(0, ...slots.map((s) => s.up));
  const maxDown = Math.max(0, ...slots.map((s) => s.down));
  // One step for both sides, so a kWh above is as tall as a kWh below.
  const step = niceStep(Math.max(maxUp, maxDown, 1), 2);
  const top = Math.max(step, Math.ceil(maxUp / step) * step);
  const bottom = Math.max(maxDown > 0 ? step : 0, Math.ceil(maxDown / step) * step);
  const scale = (height - 8) / (top + bottom || 1);
  const zero = 4 + top * scale;
  const slotW = slots.length ? W / slots.length : 0;
  const barW = Math.max(2, Math.min(28, slotW * 0.62));
  const ticks: number[] = [];
  for (let v = -bottom; v <= top; v += step) ticks.push(v);

  const pick = (px: number) => {
    if (!slots.length || slotW === 0) return;
    setSpoken(false);
    setIndex(Math.max(0, Math.min(slots.length - 1, Math.floor(px / slotW))));
  };
  const onMove = (e: PointerEvent) => pick(e.clientX - box.current!.getBoundingClientRect().left);
  const onKey = (e: KeyboardEvent) => {
    if (!slots.length || !["ArrowLeft", "ArrowRight", "Home", "End"].includes(e.key)) return;
    e.preventDefault();
    setSpoken(true);
    const last = slots.length - 1;
    const i = index ?? last;
    setIndex(e.key === "Home" ? 0 : e.key === "End" ? last : Math.max(0, Math.min(last, i + (e.key === "ArrowRight" ? 1 : -1))));
  };

  const hot = index !== null ? slots[index] : undefined;
  const readout = hot ? [hot.title, `${up.label} ${text(energy(hot.up))}`, `${down.label} ${text(energy(hot.down))}`] : null;

  return (
    <div className={styles.chart}>
      <div className={styles.legend}>
        <span><i style={{ background: up.color }} />{up.label}</span>
        <span><i style={{ background: down.color }} />{down.label}</span>
      </div>
      <div
        ref={box} className={styles.plot} tabIndex={0} role="group" aria-label={label}
        onPointerMove={onMove} onPointerLeave={() => setIndex(null)} onBlur={() => setIndex(null)}
        onFocus={(e) => slots.length && (setSpoken(e.currentTarget.matches(":focus-visible")), setIndex(slots.length - 1))} onKeyDown={onKey}
      >
        {width > 0 && (
          <svg width={width} height={height} className={styles.svg} aria-hidden="true">
            {ticks.map((v) => (
              <g key={v}>
                <line x1="0" x2={W} y1={zero - v * scale} y2={zero - v * scale} stroke={v === 0 ? "var(--line)" : "var(--raise)"} />
                <text x={W + 10} y={zero - v * scale + 4} className={styles.tick}>{energyTick(Math.abs(v))}</text>
              </g>
            ))}
            {slots.map((s, i) => {
              const cx = i * slotW + slotW / 2;
              const dim = index !== null && index !== i ? 0.35 : 1;
              return (
                <g key={i} opacity={dim}>
                  {s.up > 0 && <rect x={cx - barW / 2} y={zero - s.up * scale} width={barW} height={Math.max(1, s.up * scale)} rx="2" fill={up.color} />}
                  {s.down > 0 && <rect x={cx - barW / 2} y={zero} width={barW} height={Math.max(1, s.down * scale)} rx="2" fill={down.color} />}
                </g>
              );
            })}
          </svg>
        )}
        <div className={styles.axis} style={{ marginRight: GUTTER }}>
          {slots.map((s, i) => (i % every === 0 ? <span key={i} style={{ left: i * slotW + slotW / 2 }}>{s.label}</span> : null))}
        </div>
        {readout && index !== null && (
          <div className={styles.tip} style={{ left: Math.max(0, Math.min(width - 200, index * slotW + slotW + 8)) }}>
            <b>{readout[0]}</b>
            {readout.slice(1).map((r) => <div key={r}>{r}</div>)}
          </div>
        )}
      </div>
      <div className={styles.sr} aria-live="polite">{spoken ? readout?.join(", ") : null}</div>
    </div>
  );
}
