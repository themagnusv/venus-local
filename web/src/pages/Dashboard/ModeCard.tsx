import { Link } from "react-router";
import type { Device, Setting, WorkMode } from "../../api/types";
import { t, type Key } from "../../i18n";
import { liveStatus } from "../../ui/activity";
import { MODE } from "../../ui/modes";
import { shown } from "../../ui/setting";
import { Card } from "../../ui/Card";
import { Icon, type IconName } from "../../ui/Icon";
import { Spinner } from "../../ui/Spinner";
import styles from "./Cards.module.css";

/** The rows the mode card shows: what decides how the battery behaves in this mode. */
const ROWS: { id: string; label: Key; icon: IconName; only?: WorkMode }[] = [
  { id: "UpsChargePower", label: "mode.ups_power", icon: "gauge", only: "Ups" },
  { id: "DepthOfDischarge", label: "settings.setting_dod", icon: "battery" },
  { id: "BackupPower", label: "settings.setting_backup", icon: "socket" },
];


/** Which mode the battery is in, what that means, and the settings it runs on (the app's words). */
export function ModeCard({ device, settings }: { device: Device; settings: Setting[] | null }) {
  const mode = liveStatus(device)?.mode;
  const info = mode ? MODE[mode] : null;
  return (
    <Card
      title={t("dashboard.dashboard_mode")} className={styles.mode}
      action={
        <Link to={`/b/${device.id}/mode`} className={styles.open} aria-label={t("mode.mode_title")}>
          <Icon name="arrow" />
        </Link>
      }
    >
      <div className={styles.modeName}>{info ? t(info.name) : "—"}</div>
      {info?.description && <p className={styles.modeText}>{t(info.description)}</p>}
      <div className={styles.rows}>
        {ROWS.filter((r) => !r.only || r.only === mode).map((r) => {
          const s = settings?.find((x) => x.id === r.id);
          if (settings && !s) return null;
          const value = device.online && s?.readable && s.value !== undefined ? shown(s, s.value) : "—";
          return (
            <div key={r.id} className={styles.row}>
              <span className={styles.key}>
                <Icon name={r.icon} />
                {t(r.label)}
              </span>
              <span className={styles.value}>
                {s?.pending !== undefined && <Spinner label={shown(s, s.pending)} />}
                {value}
              </span>
            </div>
          );
        })}
      </div>
    </Card>
  );
}
