import { useId, useLayoutEffect, useMemo, useRef, useState, type KeyboardEvent, type PointerEvent } from "react";
import type { Device, EventRow } from "../../api/types";
import { clock, day, percent, power, text } from "../../format";
import { t } from "../../i18n";
import { liveStatus, reserveOf } from "../../ui/activity";
import { Card } from "../../ui/Card";
import { reducedMotion } from "../../ui/motion";
import charts from "../../ui/charts/Charts.module.css";
import { autoTicks } from "../../ui/charts/zoom";
import { RangePresets, useZoom, useZoomGestures, ZoomControls } from "../../ui/charts/Zoom";
import { bands, chargeAt, chargePoints, markers, nearest, powerScale, RANGES, runs, smoothPath, TREND_COLOR, x } from "./chart";
import { eventColor } from "./events";
import type { History } from "./useDashboard";
import styles from "./ChargeChart.module.css";

const GUTTER = 40;
const POWER_H = 84;
/** Closer than this, a dot per sample is noise: only the line and the newest dot. */
const DOT_SPACING = 6;

/** The curve reveals once per page load. */
let revealed = false;

interface Props {
  device: Device;
  /** The server isn't answering: the values stay, the now pulse stops. */
  stale: boolean;
  history: History | null;
  events: EventRow[];
  /** Readings per stretch shown. */
  points: number;
  zone: string;
  hot: number | null;
  onHot: (id: number | null) => void;
}

/**
 * The charge curve with outages and events on it, and the power under it, over the stretch the zoom
 * around shows: both zoom and scroll together; the range buttons set the stretch.
 */
export function ChargeChart({ device, stale, history, events, points, zone, hot, onHot }: Props) {
  const box = useRef<HTMLDivElement>(null);
  const [width, setWidth] = useState(0);
  const [index, setIndex] = useState<number | null>(null);
  const [reveal] = useState(() => !revealed && !reducedMotion());
  const clip = useId();

  useLayoutEffect(() => {
    const el = box.current;
    if (!el) return;
    const observer = new ResizeObserver(([entry]) => setWidth(Math.round(entry!.contentRect.width)));
    observer.observe(el);
    return () => observer.disconnect();
  }, []);

  const status = liveStatus(device);
  const zoom = useZoom();
  const shown = zoom?.view;
  const narrow = width < 500;
  const H = narrow ? 150 : 190;
  const PW = Math.max(0, width - GUTTER);

  const model = useMemo(() => {
    if (!history || PW === 0) return null;
    // What is shown: the zoom's stretch, drawn from what is loaded around it.
    const span = shown ?? { from: history.from, to: history.to };
    const samples = history.samples;
    const frame = { from: span.from, to: span.to, width: PW };
    const bucket = (span.to - span.from) / points;
    const charge = chargePoints(samples);
    // The curve ends at the live value, not at the last 15-minute bucket.
    if (status && charge.length && Date.parse(status.ts) > charge[charge.length - 1]!.t && Date.parse(status.ts) <= history.to + 60_000) {
      charge.push({ t: Math.min(Date.parse(status.ts), history.to), soc: status.soc });
    }
    const power = samples.map((s) => ({ t: Date.parse(s.ts), grid: s.gridW == null ? null : -s.gridW, backup: s.backupW ?? null }));
    const scale = powerScale(power.flatMap((p) => [p.grid ?? 0, p.backup ?? 0]));
    return {
      frame,
      charge,
      runs: runs(charge, bucket),
      power,
      scale,
      bands: bands(history.outages, frame, history.to),
      markers: markers(events, charge, frame),
      ticks: autoTicks(span, zone),
      // A dot per reading only where they stand apart.
      dots: PW / Math.max(1, power.filter((p) => p.t >= span.from && p.t <= span.to).length) >= DOT_SPACING,
    };
  }, [history, events, PW, status, zone, shown, points]);

  useLayoutEffect(() => {
    if (model) revealed = true;
  }, [model]);

  const y = (soc: number) => H - 6 - (soc / 100) * (H - 34);
  const py = (w: number) => (model ? POWER_H - 4 - ((w - model.scale.min) / (model.scale.max - model.scale.min)) * (POWER_H - 12) : 0);
  const reserve = reserveOf(status);
  const label = (ts: number) => (shown && shown.to - shown.from <= 24 * 3_600_000 ? clock(ts, zone) : `${day(ts, zone)} ${clock(ts, zone)}`);

  /** The point under the pointer or the keys, and the event there (its row in the list lights up). */
  const select = (i: number | null) => {
    const at = model && i !== null ? model.power[i] : undefined;
    setIndex(at ? i : null);
    if (!model || !at || !history) return onHot(null);
    const t0 = at.t;
    const half = (model.frame.to - model.frame.from) / points;
    onHot(model.markers.find((m) => Math.abs(Date.parse(m.event.ts) - t0) < half)?.event.id ?? null);
  };
  const pick = (px: number) => model && select(nearest(model.power, model.frame, Math.max(0, Math.min(PW, px))));
  const dragging = useZoomGestures(box, PW);
  const onMove = (e: PointerEvent) => (dragging.current ? select(null) : pick(e.clientX - box.current!.getBoundingClientRect().left));
  const onKey = (e: KeyboardEvent) => {
    if (!model || model.power.length === 0 || !["ArrowLeft", "ArrowRight", "Home", "End"].includes(e.key)) return;
    e.preventDefault();
    const last = model.power.length - 1;
    const i = index ?? last;
    select(e.key === "Home" ? 0 : e.key === "End" ? last : Math.max(0, Math.min(last, i + (e.key === "ArrowRight" ? 1 : -1))));
  };

  const point = model && index !== null ? model.power[index] : undefined;
  const readout = point
    ? [label(point.t), `${t("stats.stats_charge_chart")} ${(() => { const c = chargeAt(model!.charge, point.t); return c === null ? "—" : percent(c); })()}`,
       `${t("stats.power_grid")} ${point.grid == null ? "—" : text(power(point.grid))}`,
       `${t("stats.power_backup")} ${point.backup == null ? "—" : text(power(point.backup))}`]
    : null;

  // The range buttons set the zoom's stretch (the last day, week or month); they don't limit it.
  const segmented = (
    <RangePresets
      options={[
        { value: "day", hours: RANGES.day.hours, label: t("stats.range_day") },
        { value: "week", hours: RANGES.week.hours, label: t("stats.range_week") },
        { value: "month", hours: RANGES.month.hours, label: t("stats.range_month") },
      ]}
    />
  );

  return (
    <Card
      title={t("stats.page_power")}
      action={
        <div className={styles.actions}>
          <ZoomControls />
          {segmented}
        </div>
      }
      className={styles.card}
    >
      <div
        ref={box}
        className={`${styles.chart} ${charts.zoomable} ${reveal ? styles.arrive : ""}`}
        tabIndex={0}
        role="group"
        aria-label={t("stats.page_power")}
        onPointerMove={onMove}
        onPointerLeave={() => select(null)}
        onBlur={() => select(null)}
        onFocus={() => model && model.power.length > 0 && select(model.power.length - 1)}
        onKeyDown={onKey}
      >
        {model && (
          <>
            <svg height={H} width={width} className={styles.svg}>
              <defs>
                <clipPath id={clip}>
                  <rect className={styles.revealer} x="0" y="-10" width={PW} height={H + 20} />
                </clipPath>
              </defs>
              {/* Time divisions at each label. */}
              {model.ticks.map((tk) => (
                <line key={`t${tk.at}`} x1={x(model.frame, tk.at)} x2={x(model.frame, tk.at)} y1="0" y2={H} stroke="var(--raise)" />
              ))}
              {[0, 50, 100].map((v) => (
                <g key={v}>
                  <line x1="0" x2={PW} y1={y(v)} y2={y(v)} stroke="var(--raise)" />
                  <text x={PW + 10} y={y(v) + 4} className={styles.tick}>{percent(v)}</text>
                </g>
              ))}
              <g clipPath={`url(#${clip})`}>
                {model.charge.length > 1 && (
                  <path d={`${smoothPath(model.charge.map((p) => [x(model.frame, p.t), y(p.soc)]))} L ${x(model.frame, model.charge.at(-1)!.t)} ${H} L ${x(model.frame, model.charge[0]!.t)} ${H} Z`} fill="var(--cyan)" opacity="0.06" />
                )}
                {/* Outages over the charge fill, opaque: amber on both themes, never mixed with the fill's cyan. */}
                {model.bands.map((b) => (
                  <rect key={`band-${b.from}`} x={b.x1} y="0" width={b.x2 - b.x1} height={H} fill="color-mix(in srgb, var(--amber) 8%, var(--surface))" />
                ))}
                {model.runs.map((r, i) => (
                  <path key={i} d={smoothPath(r.points.map((p) => [x(model.frame, p.t), y(p.soc)]))} fill="none" stroke={TREND_COLOR[r.trend]} strokeWidth="2.25" strokeLinecap="round" />
                ))}
              </g>
              {/* Drawn over the opaque outage bands, so their times and the reserve line stay in view. */}
              {model.bands.map((b) => (
                <g key={b.from}>
                  {!narrow || b.running ? (
                    <text x={b.running ? b.x2 - 8 : b.x1 + 8} y="14" textAnchor={b.running ? "end" : "start"} className={styles.band}>
                      {label(b.from)}–{b.to && !b.openEnd ? label(b.to) : ""}
                    </text>
                  ) : null}
                </g>
              ))}
              {reserve !== null && (
                <g>
                  <rect x="0" y={y(reserve)} width={PW} height={H - y(reserve)} fill="var(--amber)" opacity="0.05" />
                  <line x1="0" x2={PW} y1={y(reserve)} y2={y(reserve)} stroke="var(--text-3)" strokeDasharray="3 5" />
                  <text x="6" y={y(reserve) - 6} className={styles.tick}>{t("chart.reserve")}</text>
                </g>
              )}
              {model.markers.map((m) => (
                <circle key={m.event.id} className={styles.marker} cx={m.x} cy={y(m.soc)} r={hot === m.event.id ? 8 : 5} fill="var(--surface)" stroke={eventColor(m.event.kind)} strokeWidth="2"
                  onPointerEnter={() => onHot(m.event.id)} onPointerLeave={() => onHot(null)} />
              ))}
              {/* Now: only while the stretch shown reaches it. */}
              {status && model.charge.length > 0 && model.charge.at(-1)!.t <= model.frame.to + 60_000 && (
                <g className={styles.now}>
                  <line x1={x(model.frame, model.charge.at(-1)!.t)} x2={x(model.frame, model.charge.at(-1)!.t)} y1="0" y2={H} stroke="var(--line)" />
                  {!stale && <circle className={styles.pulse} cx={x(model.frame, model.charge.at(-1)!.t)} cy={y(status.soc)} r="5" fill="none" stroke="var(--act)" strokeWidth="2" />}
                  <circle cx={x(model.frame, model.charge.at(-1)!.t)} cy={y(status.soc)} r="4.5" fill="var(--act)" />
                </g>
              )}
              {point && <line x1={x(model.frame, point.t)} x2={x(model.frame, point.t)} y1="0" y2={H} stroke="var(--text-2)" opacity="0.6" />}
            </svg>

            <div className={styles.legend}>
              <span className={styles.legendTitle}>{t("stats.power_chart")}</span>
              <span>
                <span className={styles.key} style={{ background: "var(--violet)" }} />
                {t("stats.power_backup")} <b>{status?.backupW != null ? text(power(status.backupW)) : "—"}</b>
              </span>
              <span>
                <span className={styles.key} style={{ background: "var(--slate)" }} />
                {t("stats.power_grid")} <b>{status?.gridW != null ? text(power(-status.gridW)) : "—"}</b>
              </span>
            </div>
            <svg height={POWER_H} width={width} className={styles.svg}>
              {model.bands.map((b) => (
                <rect key={b.from} x={b.x1} y="0" width={b.x2 - b.x1} height={POWER_H} fill="var(--amber)" opacity="0.07" />
              ))}
              {model.ticks.map((tk) => (
                <line key={`t${tk.at}`} x1={x(model.frame, tk.at)} x2={x(model.frame, tk.at)} y1="0" y2={POWER_H} stroke="var(--raise)" />
              ))}
              {model.scale.ticks.map((v) => (
                <g key={v}>
                  <line x1="0" x2={PW} y1={py(v)} y2={py(v)} stroke="var(--raise)" />
                  <text x={PW + 10} y={py(v) + 4} className={styles.tick}>{v === 0 ? "0" : `${v / 1000} ${t("common.unit_kw")}`}</text>
                </g>
              ))}
              <g clipPath={`url(#${clip})`}>
                {(["grid", "backup"] as const).map((k) => {
                  const pts = model.power.filter((p) => p[k] !== null).map((p) => [x(model.frame, p.t), py(p[k]!)] as [number, number]);
                  const color = k === "grid" ? "var(--slate)" : "var(--violet)";
                  return (
                    <g key={k}>
                      <polyline points={pts.map((p) => p.join(",")).join(" ")} fill="none" stroke={color} strokeWidth="1.75" strokeLinejoin="round" />
                      {pts.map((p, i) => (i === pts.length - 1 || model.dots) && <circle key={i} cx={p[0]} cy={p[1]} r={i === pts.length - 1 ? 3.5 : 1.75} fill={i === pts.length - 1 ? color : "var(--surface)"} stroke={color} strokeWidth="1.25" />)}
                    </g>
                  );
                })}
              </g>
              {point && <line x1={x(model.frame, point.t)} x2={x(model.frame, point.t)} y1="0" y2={POWER_H} stroke="var(--text-2)" opacity="0.6" />}
            </svg>
            <div className={styles.axis} style={{ marginRight: GUTTER }}>
              {model.ticks.map((tk) => (
                <span key={tk.at} style={{ left: x(model.frame, tk.at) }}>{tk.label}</span>
              ))}
            </div>
            {readout && (
              <div className={styles.tip} style={{ left: Math.min(width - 190, Math.max(0, x(model.frame, point!.t) + 12)) }}>
                <b>{readout[0]}</b>
                {readout.slice(1).map((r) => <div key={r}>{r}</div>)}
              </div>
            )}
          </>
        )}
        {!model && <div className={styles.skeleton} style={{ height: H + POWER_H + 50 }} />}
      </div>
      <div className={styles.sr} aria-live="polite">{readout?.join(", ")}</div>
    </Card>
  );
}
