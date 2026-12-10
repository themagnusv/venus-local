// The charge-and-power chart's maths, pure so it can be tested: what to draw where, no markup.
import type { EventRow, Outage, SamplePoint } from "../../api/types";
import { x, type Frame } from "../../ui/charts/scale";

export { nearest, smoothPath, x, type Frame } from "../../ui/charts/scale";

export type Range = "day" | "week" | "month";

/** How far back each range looks and how many points the server averages it into. */
export const RANGES: Record<Range, { hours: number; points: number }> = {
  day: { hours: 24, points: 96 },
  week: { hours: 24 * 7, points: 168 },
  month: { hours: 24 * 30, points: 180 },
};

/** DESIGN.md: the curve tells what happened: green rising, amber falling, cyan holding. */
export type Trend = "up" | "down" | "flat";

export const TREND_COLOR: Record<Trend, string> = { up: "var(--green)", down: "var(--amber)", flat: "var(--cyan)" };

export function trend(a: number, b: number): Trend {
  if (b - a > 0.4) return "up";
  if (a - b > 0.4) return "down";
  return "flat";
}

export interface Point {
  t: number;
  soc: number;
}

/** Charge points with their times; points without a charge are skipped. */
export function chargePoints(samples: SamplePoint[]): Point[] {
  return samples.filter((s) => s.soc != null).map((s) => ({ t: Date.parse(s.ts), soc: s.soc! }));
}

/** A stretch of the curve in one colour; a stretch never crosses missing data. */
export interface Run {
  trend: Trend;
  points: Point[];
}

/**
 * Splits the curve where its direction changes and where data is missing (a gap longer than
 * 2.5 buckets): the line is never drawn across a time nothing was recorded.
 */
export function runs(points: Point[], bucketMs: number): Run[] {
  const out: Run[] = [];
  let current: Run | null = null;
  for (let i = 1; i < points.length; i++) {
    const a = points[i - 1]!;
    const b = points[i]!;
    if (b.t - a.t > bucketMs * 2.5) {
      current = null;
      continue;
    }
    const tr = trend(a.soc, b.soc);
    if (current && current.trend === tr) current.points.push(b);
    else {
      current = { trend: tr, points: [a, b] };
      out.push(current);
    }
  }
  return out;
}

/** An outage as x positions in the frame: [running] to now, or [openEnd] where the data stops before the grid's return. */
export interface Band {
  x1: number;
  x2: number;
  from: number;
  to: number | null;
  running: boolean;
  openEnd: boolean;
}

export function bands(outages: Outage[], f: Frame, now: number): Band[] {
  return outages
    .map((o) => {
      const to = o.to ? Date.parse(o.to) : null;
      return {
        x1: x(f, Math.max(Date.parse(o.from), f.from)),
        x2: x(f, Math.min(to ?? now, f.to)),
        from: Date.parse(o.from),
        to,
        running: to === null,
        openEnd: to !== null && !o.toKnown,
      };
    })
    .filter((b) => b.x2 > b.x1);
}

/** The charge at [t], read off the curve between its neighbours; null outside the data. */
export function chargeAt(points: Point[], t: number): number | null {
  if (points.length === 0 || t < points[0]!.t || t > points[points.length - 1]!.t) return null;
  for (let i = 1; i < points.length; i++) {
    const a = points[i - 1]!;
    const b = points[i]!;
    if (t <= b.t) return a.soc + ((b.soc - a.soc) * (t - a.t)) / Math.max(1, b.t - a.t);
  }
  return points[points.length - 1]!.soc;
}

/** Events that land on the curve: inside the frame and where there is a charge to sit on. */
export function markers(events: EventRow[], points: Point[], f: Frame): { event: EventRow; x: number; soc: number }[] {
  return events.flatMap((event) => {
    const t = Date.parse(event.ts);
    if (t < f.from || t > f.to) return [];
    const soc = chargeAt(points, t);
    return soc === null ? [] : [{ event, x: x(f, t), soc }];
  });
}

/** The power axis in whole kW: 0, a line per kW, at least 1 kW tall. */
export function powerScale(values: number[]): { min: number; max: number; ticks: number[] } {
  const max = Math.max(1000, Math.ceil(Math.max(0, ...values) / 1000) * 1000);
  const min = Math.min(0, Math.floor(Math.min(0, ...values) / 1000) * 1000);
  const ticks: number[] = [];
  for (let v = min; v <= max; v += 1000) ticks.push(v);
  return { min, max, ticks };
}
