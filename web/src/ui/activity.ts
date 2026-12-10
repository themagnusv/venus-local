import type { Activity, Device, Status } from "../api/types";
import { t, type Key } from "../i18n";

/** The status only while the battery answers: an offline battery's last values aren't shown. */
export function liveStatus(device: Device): Status | null {
  return device.online && device.status ? device.status : null;
}

/** The reserve (100 − usable capacity) from the status, or from its time-left estimate. */
export function reserveOf(status: Status | null): number | null {
  return status?.reservePercent ?? status?.timeLeft?.reservePercent ?? null;
}

/** DESIGN.md: green while charging, amber while supplying, cyan while holding; grey without live values. */
export function activityColor(device: Device): string {
  if (!device.online || !device.status) return "var(--text-3)";
  switch (device.status.activity) {
    case "Charging":
      return "var(--green)";
    case "Discharging":
    case "Backup":
      return "var(--amber)";
    default:
      return "var(--cyan)";
  }
}

/** +1 charging, −1 supplying, 0 still: which way the ring's tick travels. */
export function flow(activity: Activity | undefined): -1 | 0 | 1 {
  if (activity === "Charging") return 1;
  if (activity === "Discharging" || activity === "Backup") return -1;
  return 0;
}

const LABEL: Record<Activity, Key> = {
  Charging: "common.activity_charging",
  Discharging: "common.activity_discharging",
  Backup: "common.activity_backup",
  Standby: "common.activity_standby",
  Sleeping: "common.activity_sleeping",
  Updating: "common.activity_updating",
  Bypass: "common.activity_bypass",
};

/** The app's word for what the battery is doing, or "Offline". */
export function activityLabel(device: Device): string {
  if (!device.online) return t("devices.devices_offline");
  const activity = device.status?.activity;
  return t(activity ? LABEL[activity] : "common.activity_unknown");
}
