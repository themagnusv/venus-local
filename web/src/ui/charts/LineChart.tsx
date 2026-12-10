import { useId, useLayoutEffect, useRef, useState, type KeyboardEvent, type PointerEvent } from "react";
import { nearest, smoothPath, x as at, type Axis } from "./scale";
import { useZoom, useZoomGestures } from "./Zoom";
import styles from "./Charts.module.css";

export interface Series {
  key: string;
  label: string;
  /** What the colour means everywhere (DESIGN.md): green charging, amber delivering, slate grid, violet backup, cyan charge. */
  color: string;
  /** One value per time; null is a gap (nothing recorded). */
  values: (number | null)[];
  /** A faint area under the line. */
  fill?: boolean;
}

interface Props {
  label: string;
  /** The time of each value (ms), the same for every series. */
  times: number[];
  from: number;
  to: number;
  series: Series[];
  axis: Axis;
  /** An axis label ("2 kW", "25 °C"); the readout's value ("1,250 W"). */
  tick: (v: number) => string;
  value: (v: number) => string;
  /** Dashed reference lines (−60 dBm, 100 mV). */
  guides?: number[];
  /** The time labels under the chart, and the readout's time. */
  ticks: { at: number; label: string }[];
  when: (t: number) => string;
  height?: number;
}

const GUTTER = 56;

/** A history line chart: series on one axis, gaps where nothing was recorded, a crosshair that reads every series. */
export function LineChart({ label, times, from, to, series, axis, tick, value, guides = [], ticks, when, height = 200 }: Props) {
  const box = useRef<HTMLDivElement>(null);
  const [width, setWidth] = useState(0);
  const [index, setIndex] = useState<number | null>(null);
  // The readout is spoken only when the keys move it, not under a moving pointer.
  const [spoken, setSpoken] = useState(false);
  const clip = useId();

  useLayoutEffect(() => {
    const el = box.current;
    if (!el) return;
    const observer = new ResizeObserver(([entry]) => setWidth(Math.round(entry!.contentRect.width)));
    observer.observe(el);
    return () => observer.disconnect();
  }, []);

  const W = Math.max(0, width - GUTTER);
  // Inside a zoom provider: zoom and scroll by hand, together with the other charts there.
  const zoom = useZoom();
  const dragging = useZoomGestures(box, W);
  const frame = { from, to, width: W };
  const x = (t: number) => at(frame, t);
  const y = (v: number) => height - 8 - ((v - axis.min) / (axis.max - axis.min)) * (height - 16);

  /** The runs between gaps, as smooth paths; a lone point is a dot. */
  const runs = (s: Series) => {
    const out: [number, number][][] = [];
    let run: [number, number][] = [];
    s.values.forEach((v, i) => {
      if (v === null || !Number.isFinite(v)) {
        if (run.length) out.push(run);
        run = [];
      } else run.push([x(times[i]!), y(Math.max(axis.min, Math.min(axis.max, v)))]);
    });
    if (run.length) out.push(run);
    return out;
  };

  const points = times.map((t) => ({ t }));
  const pick = (px: number) => {
    if (times.length === 0 || W === 0) return;
    setSpoken(false);
    setIndex(nearest(points, frame, Math.max(0, Math.min(W, px))));
  };
  const onMove = (e: PointerEvent) => (dragging.current ? setIndex(null) : pick(e.clientX - box.current!.getBoundingClientRect().left));
  const onKey = (e: KeyboardEvent) => {
    if (times.length === 0 || !["ArrowLeft", "ArrowRight", "Home", "End"].includes(e.key)) return;
    e.preventDefault();
    setSpoken(true);
    const last = times.length - 1;
    const i = index ?? last;
    setIndex(e.key === "Home" ? 0 : e.key === "End" ? last : Math.max(0, Math.min(last, i + (e.key === "ArrowRight" ? 1 : -1))));
  };

  const moment = index !== null ? times[index] : undefined;
  const readout = moment !== undefined && index !== null
    ? [when(moment), ...series.map((s) => `${s.label} ${s.values[index] == null ? "—" : value(s.values[index]!)}`)]
    : null;

  return (
    <div className={styles.chart}>
      {series.length > 1 && (
        <div className={styles.legend}>
          {series.map((s) => (
            <span key={s.key}>
              <i style={{ background: s.color }} />
              {s.label}
            </span>
          ))}
        </div>
      )}
      <div
        ref={box} className={zoom ? `${styles.plot} ${styles.zoomable}` : styles.plot} tabIndex={0} role="group" aria-label={label}
        onPointerMove={onMove} onPointerLeave={() => setIndex(null)} onBlur={() => setIndex(null)}
        onFocus={(e) => times.length && (setSpoken(e.currentTarget.matches(":focus-visible")), setIndex(times.length - 1))} onKeyDown={onKey}
      >
        {width > 0 && (
          <svg width={width} height={height} className={styles.svg} aria-hidden="true">
            <defs>
              <clipPath id={clip}>
                <rect x="0" y="0" width={W} height={height} />
              </clipPath>
            </defs>
            {axis.ticks.map((v) => (
              <g key={v}>
                <line x1="0" x2={W} y1={y(v)} y2={y(v)} stroke="var(--raise)" />
                <text x={W + 10} y={y(v) + 4} className={styles.tick}>{tick(v)}</text>
              </g>
            ))}
            {/* Time divisions at each label. */}
            {ticks.map((tk) => (
              <line key={`t${tk.at}`} x1={x(tk.at)} x2={x(tk.at)} y1="0" y2={height} stroke="var(--raise)" />
            ))}
            {guides.map((g) => (
              <line key={g} x1="0" x2={W} y1={y(g)} y2={y(g)} stroke="var(--text-3)" strokeDasharray="3 5" />
            ))}
            <g clipPath={`url(#${clip})`}>
              {series.map((s) =>
                runs(s).map((run, i) => (
                  <g key={`${s.key}${i}`}>
                    {s.fill && run.length > 1 && (
                      <path d={`${smoothPath(run)} L ${run.at(-1)![0]} ${height} L ${run[0]![0]} ${height} Z`} fill={s.color} opacity="0.08" />
                    )}
                    {run.length > 1 ? (
                      <path d={smoothPath(run)} fill="none" stroke={s.color} strokeWidth="2" strokeLinecap="round" strokeLinejoin="round" />
                    ) : (
                      <circle cx={run[0]![0]} cy={run[0]![1]} r="2" fill={s.color} />
                    )}
                  </g>
                )),
              )}
            </g>
            {moment !== undefined && index !== null && (
              <g>
                <line x1={x(moment)} x2={x(moment)} y1="0" y2={height} stroke="var(--text-2)" opacity="0.6" />
                {series.map((s) =>
                  s.values[index] == null ? null : <circle key={s.key} cx={x(moment)} cy={y(s.values[index]!)} r="4" fill="var(--surface)" stroke={s.color} strokeWidth="2" />,
                )}
              </g>
            )}
          </svg>
        )}
        <div className={styles.axis} style={{ marginRight: GUTTER }}>
          {ticks.map((tk) => (
            <span key={tk.at} style={{ left: x(tk.at) }}>{tk.label}</span>
          ))}
        </div>
        {readout && moment !== undefined && (
          <div className={styles.tip} style={{ left: Math.max(0, Math.min(width - 200, x(moment) + 12)) }}>
            <b>{readout[0]}</b>
            {readout.slice(1).map((r) => <div key={r}>{r}</div>)}
          </div>
        )}
      </div>
      <div className={styles.sr} aria-live="polite">{spoken ? readout?.join(", ") : null}</div>
    </div>
  );
}
