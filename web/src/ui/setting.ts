import type { Setting, SettingValue } from "../api/types";
import { percent, power, text } from "../format";
import { t } from "../i18n";

/** A setting's value as the app writes it: "2,500 W", "88%", "On" / "Off", the plain number. */
export function shown(s: Setting, v: SettingValue): string {
  if (typeof v === "boolean") return v ? t("common.on") : t("mode.rules_off");
  if (typeof v === "number" && s.unit === "W") return text(power(v));
  if (typeof v === "number" && s.unit === "%") return percent(v);
  return String(v);
}
