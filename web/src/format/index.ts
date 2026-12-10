import { locale, t, type Key } from "../i18n";
import type { TimeLeft } from "../api/types";

/** A number and its unit, kept apart so the unit can be set smaller (DESIGN.md: the Small Unit Rule). */
export interface Quantity {
  value: string;
  unit: string;
}

/** A number in the page's language, with a real minus sign. */
const number = (n: number, decimals: number) =>
  new Intl.NumberFormat(locale(), { minimumFractionDigits: decimals, maximumFractionDigits: decimals }).format(n).replace("-", "−");

/** As the app: W up to 10 kW, then kW with one decimal. */
export function power(watts: number): Quantity {
  const w = Math.round(watts) || 0; // never "-0 W"
  return Math.abs(w) >= 10_000
    ? { value: number(w / 1000, 1), unit: t("common.unit_kw") }
    : { value: number(w, 0), unit: t("common.unit_w") };
}

/** As the app: Wh below 1 kWh, kWh with two decimals, whole kWh from 100 kWh. */
export function energy(wattHours: number): Quantity {
  const wh = Math.round(wattHours);
  if (wh < 1_000) return { value: number(wh, 0), unit: t("common.unit_wh") };
  return { value: number(wh / 1000, wh >= 100_000 ? 0 : 2), unit: t("common.unit_kwh") };
}

export function temperature(celsius: number): Quantity {
  return { value: number(celsius, 1), unit: t("common.unit_celsius") };
}

export function percent(value: number): string {
  return t("settings.setting_dod_value", Math.round(value));
}

export const text = (q: Quantity) => `${q.value} ${q.unit}`;

/** An axis label for watts: "0", "500 W", "2 kW", "−2 kW" (a real minus). */
export function powerTick(watts: number): string {
  if (watts === 0) return "0";
  const sign = watts < 0 ? "−" : "";
  const w = Math.abs(watts);
  return w >= 1000 && w % 1000 === 0 ? `${sign}${w / 1000} ${t("common.unit_kw")}` : `${sign}${number(w, 0)} ${t("common.unit_w")}`;
}

/** An axis label for energy: whole kWh without decimals ("3 kWh"), else as energy(). */
export function energyTick(wattHours: number): string {
  if (wattHours === 0) return "0";
  return wattHours >= 1000 && wattHours % 1000 === 0 ? `${wattHours / 1000} ${t("common.unit_kwh")}` : text(energy(wattHours));
}

/** "25 min", "3 h", "3 h 40 min" (the server has rounded already). */
export function duration(minutes: number): string {
  const h = Math.floor(minutes / 60);
  const m = minutes % 60;
  if (h >= 1 && m > 0) return t("dashboard.dashboard_hours_minutes", h, m);
  if (h >= 1) return t("dashboard.dashboard_hours", h);
  return t("dashboard.dashboard_minutes", m);
}

/** "≈ 25 min until full", "≈ 3 h until empty", "Empty"; null when there's nothing to say. */
export function timeLeft(left: TimeLeft | null | undefined): string | null {
  if (!left) return null;
  if (left.kind === "atReserve") return t("dashboard.dashboard_time_left_reserve");
  if (left.minutes == null) return null;
  if (left.kind === "untilFull") return t("dashboard.dashboard_time_until_full", duration(left.minutes));
  if (left.kind === "untilReserve") return t("dashboard.dashboard_time_until_reserve", duration(left.minutes));
  return null;
}

/** The app's words for a Wi-Fi signal: −60 / −70 / −80 dBm. */
export function signal(dbm: number): string {
  const key: Key =
    dbm >= -60 ? "stats.signal_excellent" : dbm >= -70 ? "stats.signal_good" : dbm >= -80 ? "stats.signal_fair" : "stats.signal_poor";
  return t(key);
}

/** "14:20" in the server's time zone (the battery's clock and the statistics' days follow it). */
export function clock(iso: string | number, zone: string): string {
  return new Intl.DateTimeFormat(locale(), { hour: "2-digit", minute: "2-digit", hourCycle: "h23", timeZone: zone }).format(new Date(iso));
}

/** "14:20:05" in the server's time zone, as a function made once for many lines. */
export function secondsClock(zone: string): (iso: string) => string {
  const f = new Intl.DateTimeFormat(locale(), { hour: "2-digit", minute: "2-digit", second: "2-digit", hourCycle: "h23", timeZone: zone });
  return (iso) => f.format(new Date(iso));
}

/** "30 Nov" in the server's time zone. */
export function day(iso: string | number, zone: string): string {
  return new Intl.DateTimeFormat(locale(), { day: "numeric", month: "short", timeZone: zone }).format(new Date(iso));
}

/** "30 Nov", with the year when it isn't this one ("30 Nov 2025"), in the server's time zone. */
export function date(iso: string | number, zone: string, now: number = Date.now()): string {
  const year = (at: string | number) => new Intl.DateTimeFormat("en", { year: "numeric", timeZone: zone }).format(new Date(at));
  if (year(iso) === year(now)) return day(iso, zone);
  return new Intl.DateTimeFormat(locale(), { day: "numeric", month: "short", year: "numeric", timeZone: zone }).format(new Date(iso));
}

/** "30 Nov 02:14" in the server's time zone (with the year when it isn't this one). */
export function moment(iso: string | number, zone: string): string {
  return `${date(iso, zone)} ${clock(iso, zone)}`;
}

/** "just now", "4 min ago", "3 h ago", then "30 Nov 02:14". */
export function ago(iso: string, zone: string, now: number = Date.now()): string {
  const minutes = Math.floor((now - Date.parse(iso)) / 60_000);
  if (minutes < 1) return t("common.just_now");
  if (minutes < 60) return t("common.minutes_ago", minutes);
  if (minutes < 24 * 60) return t("common.hours_ago", Math.floor(minutes / 60));
  return moment(iso, zone);
}

/** A length in seconds: "40 s" under a minute, else as duration(). */
export function seconds(s: number): string {
  return s < 60 ? t("common.seconds", Math.round(s)) : duration(Math.round(s / 60));
}

/** A share 0..1 as "99.8 %". */
export function share(value: number): string {
  // Rounded down: any time away shows under 100%.
  const p = Math.floor(value * 1000) / 10;
  return t("settings.setting_dod_value", number(p, Number.isInteger(p) ? 0 : 1));
}

/** "820 kB", "42 MB", "1.2 GB": one decimal below 10; rounded before the unit is chosen. */
export function bytes(n: number): string {
  const units: [number, Key][] = [[1e9, "common.unit_gb"], [1e6, "common.unit_mb"], [1e3, "common.unit_kb"]];
  for (const [size, unit] of units) {
    const v = n / size;
    const decimals = v < 10 ? 1 : 0;
    const rounded = Math.round(v * 10 ** decimals) / 10 ** decimals;
    if (rounded >= 1 || size === 1e3) return `${number(rounded, rounded < 10 && rounded > 0 ? 1 : 0)} ${t(unit)}`;
  }
  return "";
}

/** "1 day", "3 days" (Ukrainian plural forms too); hours that aren't whole days as "36 h". */
export function keepTime(hours: number): string {
  if (hours % 24 !== 0) return duration(hours * 60);
  const days = hours / 24;
  const form = new Intl.PluralRules(locale()).select(days);
  const key: Key = form === "one" ? "server_settings.days_one" : form === "few" ? "server_settings.days_few" : form === "many" ? "server_settings.days_many" : "server_settings.days_other";
  return t(key, days);
}

/** A source commit is shown short, as git does; "dev" and release names as they are. */
export function version(v: string): string {
  return /^[0-9a-f]{40}$/.test(v) ? v.slice(0, 7) : v;
}
