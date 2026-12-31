import { useState } from "react";
import { api } from "../../api/http";
import { t, type Key } from "../../i18n";
import { Card } from "../../ui/Card";
import { Icon } from "../../ui/Icon";
import { Spinner } from "../../ui/Spinner";
import { Switch } from "../../ui/Switch";
import styles from "./Integrations.module.css";

/** The alert kinds in the pairs a person thinks of: a problem and its end go together. */
const GROUPS: { label: Key; kinds: string[] }[] = [
  { label: "event_plain.LowBattery", kinds: ["LowBattery", "BatteryRecovered"] },
  { label: "event_plain.Offline", kinds: ["Offline", "BackOnline"] },
  { label: "integrations.grid", kinds: ["GridLost", "GridBack"] },
  { label: "event_plain.BatteryFailure", kinds: ["BatteryFailure"] },
  { label: "event_plain.ProtectionTrip", kinds: ["ProtectionTrip", "ProtectionCleared"] },
  { label: "event_plain.OtherServerDown", kinds: ["OtherServerDown", "OtherServerBack"] },
];

/** Which alerts go to the integrations; one switched off is still recorded (Events shows it). */
export function AlertKindsCard({ kinds, onChanged }: { kinds: Record<string, boolean>; onChanged: (k: Record<string, boolean>) => void }) {
  const [busy, setBusy] = useState<Key | null>(null);
  const [failed, setFailed] = useState(false);

  const set = async (group: (typeof GROUPS)[number], on: boolean) => {
    setBusy(group.label);
    setFailed(false);
    try {
      onChanged(await api.setAlertKinds(Object.fromEntries(group.kinds.map((k) => [k, on]))));
    } catch {
      setFailed(true);
    } finally {
      setBusy(null);
    }
  };

  return (
    <Card title={t("integrations.alerts")}>
      <ul className={styles.kinds}>
        {/* The server names only kinds it can raise: the last pair needs a second server. */}
        {GROUPS.filter((g) => g.kinds.some((k) => k in kinds)).map((g) => (
          <li key={g.label}>
            <span>{t(g.label)}</span>
            <span className={styles.switch}>
              {busy === g.label && <Spinner size={16} label={t(g.label)} />}
              <Switch on={g.kinds.every((k) => kinds[k] !== false)} label={t(g.label)} disabled={busy !== null} onChange={(v) => void set(g, v)} />
            </span>
          </li>
        ))}
      </ul>
      {failed && (
        <p className={styles.error} role="alert">
          <Icon name="alert" size={16} />
          {t("common.change_failed")}
        </p>
      )}
    </Card>
  );
}
