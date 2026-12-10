import type { Alert, EventRow } from "../../api/types";
import { t, type Key } from "../../i18n";
import type { IconName } from "../../ui/Icon";

interface Kind {
  text: Key;
  /** Without the event's values (stored before the server kept them, or a battery failure). */
  plain: Key;
  color: string;
  icon: IconName;
}

/** What each event looks like; the text is written here from the event's values, in the page's language. */
const KINDS: Record<string, Kind> = {
  LowBattery: { text: "event.LowBattery", plain: "event_plain.LowBattery", color: "var(--amber)", icon: "alert" },
  BatteryRecovered: { text: "event.BatteryRecovered", plain: "event_plain.BatteryRecovered", color: "var(--green)", icon: "charge" },
  Offline: { text: "event.Offline", plain: "event_plain.Offline", color: "var(--red)", icon: "off" },
  BackOnline: { text: "event.BackOnline", plain: "event_plain.BackOnline", color: "var(--cyan)", icon: "check" },
  GridLost: { text: "event.GridLost", plain: "event_plain.GridLost", color: "var(--amber)", icon: "off" },
  GridBack: { text: "event.GridBack", plain: "event_plain.GridBack", color: "var(--cyan)", icon: "grid" },
  ProtectionTrip: { text: "event.ProtectionTrip", plain: "event_plain.ProtectionTrip", color: "var(--red)", icon: "alert" },
  ProtectionCleared: { text: "event.ProtectionCleared", plain: "event_plain.ProtectionCleared", color: "var(--cyan)", icon: "check" },
  ProtectionFlags: { text: "event.ProtectionFlags", plain: "event_plain.ProtectionFlags", color: "var(--text-2)", icon: "list" },
};

/** Inverter fault numbers in a protection trip that have a name (the server's ProtectionFlags.FAULTS). */
const FAULTS: Record<string, Key> = { "12": "event.ProtectionTripOverload" };

/** A battery failure: live as BatteryFailure, stored as battery-incident; red like offline. */
const FAILURE = { color: "var(--red)", icon: "alert" as IconName };
const isFailure = (kind: string) => kind === "BatteryFailure" || kind === "battery-incident";

/** A kind newer than this page: told neutrally. */
const OTHER = { color: "var(--text-2)", icon: "list" as IconName };

/** The server's two failure titles are fixed words, not prose: they tell a restart from a battery that stopped answering. */
function failureText(title: string): string {
  if (title === "Battery restarted") return t("events.restarted");
  if (title === "Battery stopped answering") return t("events.stopped");
  return t("event_plain.BatteryFailure");
}

export function eventColor(kind: string): string {
  return KINDS[kind]?.color ?? (isFailure(kind) ? FAILURE : OTHER).color;
}

export function eventIcon(kind: string): IconName {
  return KINDS[kind]?.icon ?? (isFailure(kind) ? FAILURE : OTHER).icon;
}

/** The event in the page's words: with its values when the server sent them, else by its kind alone. */
export function eventText(e: EventRow): string {
  const kind = KINDS[e.kind];
  if (!kind) return isFailure(e.kind) ? failureText(e.title) : t("event_plain.other");
  // Events stored before the server sent values have an empty map.
  if (!e.params || Object.keys(e.params).length === 0) return t(kind.plain);
  const fault = e.kind === "ProtectionTrip" && e.params.fault ? FAULTS[e.params.fault] : undefined;
  if (fault) return t(fault);
  return t(kind.text, e.params.name ?? "", e.params.soc ?? "", e.params.code ?? "");
}

/** An alert from the live stream, shaped like a stored event (it is stored by the time anyone refetches). */
function fromAlert(a: Alert): EventRow {
  // Negative, so never a stored id; the kind keeps two alerts of one moment apart.
  return { id: -(Date.parse(a.at) * 16 + Object.keys(KINDS).indexOf(a.kind) + 1), deviceId: a.deviceId, ts: a.at, kind: a.kind, severity: a.severity === "warning" ? "warning" : "info", title: a.title, message: a.message, params: a.params };
}

/** Fetched events and live alerts for one battery, newest first, each once. */
export function merge(fetched: EventRow[], liveAlerts: Alert[], deviceId: string, since: number): EventRow[] {
  const seen = new Set(fetched.map((e) => `${e.kind}@${Date.parse(e.ts)}`));
  const fresh = liveAlerts
    .filter((a) => a.deviceId === deviceId && Date.parse(a.at) >= since && !seen.has(`${a.kind}@${Date.parse(a.at)}`))
    .map(fromAlert);
  return [...fresh, ...fetched].sort((a, b) => Date.parse(b.ts) - Date.parse(a.ts));
}
