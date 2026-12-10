import type { Device, Energy } from "../../api/types";
import { energy, signal, temperature, type Quantity } from "../../format";
import { t } from "../../i18n";
import { liveStatus } from "../../ui/activity";
import { Card } from "../../ui/Card";
import { Icon } from "../../ui/Icon";
import styles from "./Cards.module.css";

function Figure({ label, color, value }: { label: string; color: string; value: Quantity | null }) {
  return (
    <div className={styles.fact}>
      <div className={styles.factLabel}>
        <span className={styles.dot} style={{ background: color }} />
        {label}
      </div>
      <div className={styles.factValue}>
        {value ? (
          <>
            {value.value}
            <span className={styles.unit}>{value.unit}</span>
          </>
        ) : (
          "—"
        )}
      </div>
    </div>
  );
}

/** Today's energy (since midnight in the server's zone) and the battery's temperature and Wi-Fi. */
export function TodayCard({ device, today }: { device: Device; today: Energy | null }) {
  const live = liveStatus(device);
  const temp = live?.temperatureC != null ? temperature(live.temperatureC) : null;
  return (
    <Card title={t("dashboard.dashboard_today")} className={styles.today}>
      <div className={styles.facts}>
        <Figure label={t("dashboard.dashboard_charged")} color="var(--green)" value={today ? energy(today.gridInWh) : null} />
        <Figure label={t("dashboard.dashboard_discharged")} color="var(--amber)" value={today ? energy(today.deliveredWh) : null} />
      </div>
      <div className={styles.rows}>
        <div className={styles.row}>
          <span className={styles.key}>
            <Icon name="temp" />
            {t("dashboard.dashboard_temperature")}
          </span>
          <span>{temp ? `${temp.value} ${temp.unit}` : "—"}</span>
        </div>
        <div className={styles.row}>
          <span className={styles.key}>
            <Icon name="wifi" />
            {t("settings.details_signal")}
          </span>
          <span>{live?.wifiRssi != null ? signal(live.wifiRssi) : "—"}</span>
        </div>
      </div>
    </Card>
  );
}
