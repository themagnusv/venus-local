// The Energy tab's calendar, as the app's (StatsSlots, StatisticsViewModel): pure, so it can be tested.
import type { EnergyBucket, Period } from "../../api/types";
import { locale } from "../../i18n";
import type { Slot } from "../../ui/charts/MirroredBars";

/** A calendar date "2026-12-08". */
export type Day = string;

const pad = (n: number) => String(n).padStart(2, "0");
const parse = (d: Day) => d.split("-").map(Number) as [number, number, number];
const utc = (d: Day) => {
  const [y, m, day] = parse(d);
  return Date.UTC(y, m - 1, day, 12);
};
const fromUtc = (ms: number): Day => {
  const d = new Date(ms);
  return `${d.getUTCFullYear()}-${pad(d.getUTCMonth() + 1)}-${pad(d.getUTCDate())}`;
};

/** Today in [zone]. */
export function today(zone: string, at = Date.now()): Day {
  return new Intl.DateTimeFormat("en-CA", { timeZone: zone, year: "numeric", month: "2-digit", day: "2-digit" }).format(at);
}

/** The period one step before or after [date] (as the app: a month back from 31 March is 28/29 February). */
export function shift(period: Period, date: Day, steps: number): Day {
  const [y, m, d] = parse(date);
  if (period === "day") return fromUtc(utc(date) + steps * 86_400_000);
  if (period === "month" || period === "year") {
    const months = period === "month" ? steps : steps * 12;
    const target = new Date(Date.UTC(y, m - 1 + months, 1, 12));
    const last = new Date(Date.UTC(target.getUTCFullYear(), target.getUTCMonth() + 1, 0, 12)).getUTCDate();
    return `${target.getUTCFullYear()}-${pad(target.getUTCMonth() + 1)}-${pad(Math.min(d, last))}`;
  }
  return date;
}

/** Whether the next period would start after today (the app stops there). */
export function atLatest(period: Period, date: Day, now: Day): boolean {
  if (period === "total") return true;
  return shift(period, date, 1).slice(0, period === "day" ? 10 : period === "month" ? 7 : 4) > now.slice(0, period === "day" ? 10 : period === "month" ? 7 : 4);
}

/** The period's title: the long date, "December 2026", "2026"; Total has none. */
export function title(period: Period, date: Day): string {
  const at = utc(date);
  if (period === "day") return new Intl.DateTimeFormat(locale(), { dateStyle: "long", timeZone: "UTC" }).format(at);
  if (period === "month") return new Intl.DateTimeFormat(locale(), { month: "long", year: "numeric", timeZone: "UTC" }).format(at);
  if (period === "year") return date.slice(0, 4);
  return "";
}

const partsFormat = new Map<string, Intl.DateTimeFormat>();

/** A moment's year, month, day and hour on [zone]'s clock (one formatter per zone, made once). */
function parts(ms: number, zone: string) {
  let format = partsFormat.get(zone);
  if (!format) {
    format = new Intl.DateTimeFormat("en-GB", { timeZone: zone, hourCycle: "h23", year: "numeric", month: "numeric", day: "numeric", hour: "numeric" });
    partsFormat.set(zone, format);
  }
  const p = format.formatToParts(ms);
  const get = (type: string) => Number(p.find((x) => x.type === type)!.value);
  return { y: get("year"), m: get("month"), d: get("day"), h: get("hour") };
}

/**
 * The buckets laid onto the full calendar (24 hours, every day of the month, 12 months), so empty
 * periods show as gaps; Total has one slot per year present. Above: charged; below: delivered.
 */
export function slots(period: Period, date: Day, buckets: EnergyBucket[], zone: string): Slot[] {
  const local = buckets.map((b) => ({ ...parts(Date.parse(b.start), zone), b }));
  const sum = (match: (p: (typeof local)[number]) => boolean) => {
    const hit = local.filter(match);
    return { up: hit.reduce((a, x) => a + x.b.gridInWh, 0), down: hit.reduce((a, x) => a + x.b.gridOutWh + x.b.backupWh, 0) };
  };
  const [year, month] = parse(date);
  if (period === "day") {
    return Array.from({ length: 24 }, (_, h) => ({ label: `${pad(h)}:00`, title: `${pad(h)}:00–${pad(h + 1)}:00`, ...sum((p) => p.h === h) }));
  }
  if (period === "month") {
    const days = new Date(Date.UTC(year, month, 0)).getUTCDate();
    const long = new Intl.DateTimeFormat(locale(), { day: "numeric", month: "long", weekday: "long", timeZone: "UTC" });
    return Array.from({ length: days }, (_, i) => ({ label: String(i + 1), title: long.format(Date.UTC(year, month - 1, i + 1, 12)), ...sum((p) => p.d === i + 1) }));
  }
  if (period === "year") {
    const short = new Intl.DateTimeFormat(locale(), { month: "short", timeZone: "UTC" });
    const long = new Intl.DateTimeFormat(locale(), { month: "long", year: "numeric", timeZone: "UTC" });
    return Array.from({ length: 12 }, (_, i) => ({ label: short.format(Date.UTC(year, i, 15)), title: long.format(Date.UTC(year, i, 15)), ...sum((p) => p.m === i + 1) }));
  }
  const years = [...new Set(local.map((p) => p.y))].sort();
  return years.map((y) => ({ label: String(y), title: String(y), ...sum((p) => p.y === y) }));
}

/** Which slots get a label under the axis. */
export const labelEvery: Record<Period, number> = { day: 6, month: 5, year: 1, total: 1 };
