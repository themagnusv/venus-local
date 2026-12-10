// Chart maths shared by every chart: positions, the smooth curve, the nearest point, the axes.
// Pure, so it can be tested; no markup.

/** A time window drawn [width] pixels wide. */
export interface Frame {
  from: number;
  to: number;
  width: number;
}

export const x = (f: Frame, t: number) => ((t - f.from) / (f.to - f.from)) * f.width;

/** A smooth line through the points that never overshoots between two of them. */
export function smoothPath(pts: [number, number][]): string {
  if (pts.length === 0) return "";
  let d = `M${pts[0]![0].toFixed(1)} ${pts[0]![1].toFixed(1)}`;
  for (let i = 0; i < pts.length - 1; i++) {
    const p0 = pts[i - 1] ?? pts[i]!;
    const p1 = pts[i]!;
    const p2 = pts[i + 1]!;
    const p3 = pts[i + 2] ?? p2;
    const lo = Math.min(p1[1], p2[1]);
    const hi = Math.max(p1[1], p2[1]);
    const clamp = (v: number) => Math.max(lo, Math.min(hi, v));
    const c1x = p1[0] + (p2[0] - p0[0]) / 6;
    const c1y = clamp(p1[1] + (p2[1] - p0[1]) / 6);
    const c2x = p2[0] - (p3[0] - p1[0]) / 6;
    const c2y = clamp(p2[1] - (p3[1] - p1[1]) / 6);
    d += ` C${c1x.toFixed(1)} ${c1y.toFixed(1)} ${c2x.toFixed(1)} ${c2y.toFixed(1)} ${p2[0].toFixed(1)} ${p2[1].toFixed(1)}`;
  }
  return d;
}

/** The item nearest to [px] in time. */
export function nearest<T extends { t: number }>(items: T[], f: Frame, px: number): number {
  if (items.length === 0) return -1;
  const t = f.from + (px / f.width) * (f.to - f.from);
  let best = 0;
  for (let i = 1; i < items.length; i++) if (Math.abs(items[i]!.t - t) < Math.abs(items[best]!.t - t)) best = i;
  return best;
}

/** How far [zone]'s clock is ahead of UTC at [at]. */
function zoneOffsetMs(at: number, zone: string): number {
  const parts = new Intl.DateTimeFormat("en-GB", {
    timeZone: zone, hourCycle: "h23", year: "numeric", month: "2-digit", day: "2-digit", hour: "2-digit", minute: "2-digit", second: "2-digit",
  }).formatToParts(new Date(at));
  const get = (type: string) => Number(parts.find((p) => p.type === type)!.value);
  const local = Date.UTC(get("year"), get("month") - 1, get("day"), get("hour"), get("minute"), get("second"));
  return local - Math.floor(at / 1000) * 1000;
}

/** Moments on whole [stepHours] in [zone]'s clock inside the frame (every 6 h, each midnight, …). */
export function everyHours(f: Frame, stepHours: number, zone: string): number[] {
  const step = stepHours * 3_600_000;
  const offset = zoneOffsetMs(f.from, zone);
  const first = Math.ceil((f.from + offset) / step) * step - offset;
  const out: number[] = [];
  for (let t = first; t <= f.to; ) {
    out.push(t);
    // A clock change between two ticks moves the next one by the change, so it stays on the hour.
    const next = t + step;
    t = next + zoneOffsetMs(t, zone) - zoneOffsetMs(next, zone);
  }
  return out;
}

/** An axis from [min] to [max] in steps of [step], widened to whole steps around the values. */
export interface Axis {
  min: number;
  max: number;
  ticks: number[];
}

/**
 * A plain axis for [values]: whole [step]s around them, or a fixed [min]..[max] when given (a range
 * the data may not fill, like 0–100 %).
 */
export function axis(values: number[], step: number, fixed: { min?: number; max?: number } = {}): Axis {
  const real = values.filter((v) => Number.isFinite(v));
  const lo = fixed.min ?? Math.floor((real.length ? Math.min(...real) : 0) / step) * step;
  let hi = fixed.max ?? Math.ceil((real.length ? Math.max(...real) : step) / step) * step;
  if (hi <= lo) hi = lo + step;
  const ticks: number[] = [];
  for (let v = lo; v <= hi + step / 1000; v += step) ticks.push(Math.round(v * 1000) / 1000);
  return { min: lo, max: hi, ticks };
}

/** A step that gives about [count] ticks over [span]: the nearest 1, 2 or 5 times a power of ten. */
export function niceStep(span: number, count = 4): number {
  if (span <= 0) return 1;
  const raw = span / count;
  const power = 10 ** Math.floor(Math.log10(raw));
  const unit = raw / power;
  return (unit < 1.5 ? 1 : unit < 3 ? 2 : unit < 7 ? 5 : 10) * power;
}
