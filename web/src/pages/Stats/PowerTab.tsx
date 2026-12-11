import { memo } from "react";
import { power, text } from "../../format";
import { t } from "../../i18n";
import { Card } from "../../ui/Card";
import { ChargeChart, PowerChart } from "./lines";
import { Empty, Placeholder, Rows, Tile } from "./parts";
import { useHistory } from "./useStats";
import styles from "./Stats.module.css";

const values = (xs: (number | undefined)[]) => xs.filter((v): v is number => v !== undefined && Number.isFinite(v));

/** Charge and power over the window, as the app's page: lowest and highest charge, the two charts, the peaks. */
export const PowerTab = memo(function PowerTab({ deviceId, zone }: { deviceId: string; zone: string }) {
  const { view, failed } = useHistory(deviceId, false);
  if (!view) return failed ? <Empty text={t("stats.hub_failed_title")} /> : <Placeholder />;
  if (view.visible.length === 0 && view.samples.length === 0) return <Empty />;
  const frame = { from: view.from, to: view.to, zone };
  // The figures describe the stretch shown.
  const soc = values(view.visible.map((s) => s.soc));
  const battery = values(view.visible.map((s) => s.batteryW));
  const backup = values(view.visible.map((s) => s.backupW));
  const w = (v: number | null) => (v === null ? null : text(power(v)));

  return (
    <div className={styles.grid}>
      <div className={styles.main}>
        <ChargeChart samples={view.samples} {...frame} />
        <PowerChart samples={view.samples} {...frame} />
      </div>
      <div className={styles.side}>
        <div className={styles.tiles}>
          <Tile label={t("stats.power_lowest_charge")} color="var(--amber)" value={soc.length ? { value: String(Math.round(Math.min(...soc))), unit: "%" } : null} />
          <Tile label={t("stats.power_highest_charge")} color="var(--green)" value={soc.length ? { value: String(Math.round(Math.max(...soc))), unit: "%" } : null} />
        </div>
        <Card>
          <Rows
            rows={[
              [t("stats.power_peak_charge"), w(battery.length ? Math.max(0, ...battery) : null)],
              [t("stats.power_peak_discharge"), w(battery.length ? Math.max(0, ...battery.map((v) => -v)) : null)],
              [t("stats.power_backup_average"), w(backup.length ? backup.reduce((a, b) => a + b, 0) / backup.length : null)],
            ]}
          />
        </Card>
      </div>
    </div>
  );
});
