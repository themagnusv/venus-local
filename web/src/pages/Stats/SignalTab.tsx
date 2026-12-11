import { memo } from "react";
import { signal } from "../../format";
import { t } from "../../i18n";
import { Card } from "../../ui/Card";
import { LineChart } from "../../ui/charts/LineChart";
import { axis } from "../../ui/charts/scale";
import { frameProps, pick, timesOf } from "./lines";
import { Empty, Note, Placeholder, Rows } from "./parts";
import { useHistory } from "./useStats";
import styles from "./Stats.module.css";

const dbm = (v: number) => `${v < 0 ? "−" : ""}${Math.abs(Math.round(v))} dBm`;
const worded = (v: number) => `${signal(v)} · ${dbm(v)}`;

/** The Wi-Fi signal over the window, as the app's page: the line with its guides, latest / average / weakest, the app's advice. */
export const SignalTab = memo(function SignalTab({ deviceId, zone }: { deviceId: string; zone: string }) {
  const { view, failed } = useHistory(deviceId, false);
  if (!view) return failed ? <Empty text={t("stats.hub_failed_title")} /> : <Placeholder />;
  // The figures describe the stretch shown.
  const rssi = view.visible.map((s) => s.wifiRssi).filter((v): v is number => v !== undefined);
  if (rssi.length === 0) return <Empty text={t("stats.signal_empty")} />;
  const average = rssi.reduce((a, b) => a + b, 0) / rssi.length;

  return (
    <div className={styles.grid}>
      <div className={styles.main}>
        <Card title={t("stats.signal_title")}>
          <LineChart
            label={t("stats.signal_title")} times={timesOf(view.samples)}
            series={[{ key: "rssi", label: t("stats.page_signal"), color: "var(--slate)", values: pick(view.samples, (s) => s.wifiRssi), fill: true }]}
            axis={axis([], 10, { min: -90, max: -30 })} guides={[-60, -70, -80]} tick={dbm} value={worded}
            {...frameProps({ from: view.from, to: view.to, zone })}
          />
        </Card>
      </div>
      <div className={styles.side}>
        <Card>
          <Rows
            rows={[
              [t("stats.signal_latest"), worded(rssi.at(-1)!)],
              [t("stats.signal_average"), worded(average)],
              [t("stats.signal_weakest"), worded(Math.min(...rssi))],
            ]}
          />
        </Card>
        <Note>{t("stats.signal_explain")}</Note>
      </div>
    </div>
  );
});
