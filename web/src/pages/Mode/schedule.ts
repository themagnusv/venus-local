import type { Day, Range, Rule, RuleAction, Schedule } from "../../api/types";
import { power, text } from "../../format";
import { locale, t, type Key } from "../../i18n";

/** Monday first, as the battery's week. */
export const DAYS: Day[] = ["MONDAY", "TUESDAY", "WEDNESDAY", "THURSDAY", "FRIDAY", "SATURDAY", "SUNDAY"];
const WEEKDAYS = DAYS.slice(0, 5);
const WEEKENDS = DAYS.slice(5);

export const ACTIONS: { action: RuleAction; label: Key; icon: "charge" | "supply" | "mode"; color: string }[] = [
  { action: "Charge", label: "mode.rule_charge", icon: "charge", color: "var(--green)" },
  { action: "Discharge", label: "mode.rule_discharge", icon: "supply", color: "var(--amber)" },
  { action: "SelfConsumption", label: "mode.rule_self", icon: "mode", color: "var(--cyan)" },
];
export const actionOf = (a: RuleAction) => ACTIONS.find((x) => x.action === a)!;

export const minutes = (hm: string) => {
  const [h, m] = hm.split(":").map(Number);
  return (h ?? 0) * 60 + (m ?? 0);
};
export const hm = (min: number) => `${String(Math.floor(min / 60)).padStart(2, "0")}:${String(min % 60).padStart(2, "0")}`;

/** The day's short name in the page's language ("Mon", "пн"); 2024-01-01 was a Monday. */
export function dayName(d: Day): string {
  return new Intl.DateTimeFormat(locale(), { weekday: "short", timeZone: "UTC" }).format(Date.UTC(2024, 0, 1 + DAYS.indexOf(d)));
}

const same = (a: Day[], b: Day[]) => a.length === b.length && b.every((d) => a.includes(d));

/** As the app: Every day, Weekdays, Weekends, or the short names in week order. */
export function daysText(days: Day[]): string {
  if (same(days, DAYS)) return t("mode.rule_every_day");
  if (same(days, WEEKDAYS)) return t("mode.rule_weekdays");
  if (same(days, WEEKENDS)) return t("mode.rule_weekends");
  return DAYS.filter((d) => days.includes(d)).map(dayName).join(", ");
}

export const PRESETS: { days: Day[]; label: Key }[] = [
  { days: DAYS, label: "mode.rule_every_day" },
  { days: WEEKDAYS, label: "mode.rule_weekdays" },
  { days: WEEKENDS, label: "mode.rule_weekends" },
];

/** "Charge · 2,500 W"; Automatic has no power. */
export function whatText(rule: Pick<Rule, "action" | "powerW">): string {
  const label = t(actionOf(rule.action).label);
  return rule.action === "SelfConsumption" ? label : `${label} · ${text(power(rule.powerW))}`;
}

/** The power an action may use; none for Automatic. */
export function powerRange(action: RuleAction, schedule: Schedule): Range | null {
  if (action === "SelfConsumption") return null;
  return action === "Charge" ? schedule.chargePowerW : schedule.dischargePowerW;
}

export function clampPower(watts: number, range: Range | null, step: number): number {
  if (!range) return watts;
  const stepped = Math.round(watts / step) * step;
  return Math.min(range.max, Math.max(range.min, stepped));
}

/** The first slot no rule uses, or null when the schedule is full. */
export function freeSlot(rules: Rule[], maxRules: number): number | null {
  for (let slot = 0; slot < maxRules; slot++) if (!rules.some((r) => r.slot === slot)) return slot;
  return null;
}

/** The app's new rule: 00:00–06:00, every day, charging at 800 W (within the range), on. */
export function newRule(slot: number, schedule: Schedule): Rule {
  return { slot, start: "00:00", end: "06:00", days: [...DAYS], action: "Charge", powerW: clampPower(800, schedule.chargePowerW, schedule.powerStepW), enabled: true };
}

export type RuleError = "time" | "days" | null;
export function ruleError(rule: Rule): RuleError {
  if (minutes(rule.end) <= minutes(rule.start)) return "time";
  if (rule.days.length === 0) return "days";
  return null;
}

/** The rules of one day by start, with their minutes. */
export function rulesOn(rules: Rule[], day: Day): (Rule & { from: number; to: number })[] {
  return rules
    .filter((r) => r.days.includes(day))
    .map((r) => ({ ...r, from: minutes(r.start), to: minutes(r.end) }))
    .filter((r) => r.to > r.from)
    .sort((a, b) => a.from - b.from);
}

/** The day of the week and the minute of the day in [zone]: the battery's clock follows the server's. */
export function nowIn(zone: string, at = Date.now()): { day: Day; minute: number } {
  const parts = new Intl.DateTimeFormat("en-GB", { timeZone: zone, weekday: "long", hour: "2-digit", minute: "2-digit", hourCycle: "h23" }).formatToParts(at);
  const get = (type: string) => parts.find((p) => p.type === type)?.value ?? "";
  return { day: get("weekday").toUpperCase() as Day, minute: Number(get("hour")) * 60 + Number(get("minute")) };
}

/** The date of each day of this week (Monday first) in [zone], for the day picker: "8 Dec". */
export function weekDates(zone: string, at = Date.now()): string[] {
  const today = DAYS.indexOf(nowIn(zone, at).day);
  const parts = new Intl.DateTimeFormat("en-CA", { timeZone: zone, year: "numeric", month: "2-digit", day: "2-digit" }).format(at).split("-").map(Number);
  const fmt = new Intl.DateTimeFormat(locale(), { day: "numeric", month: "short", timeZone: "UTC" });
  // Calendar days counted at noon UTC, so a clock change never moves one.
  return DAYS.map((_, i) => fmt.format(Date.UTC(parts[0]!, parts[1]! - 1, parts[2]! + i - today, 12)));
}
