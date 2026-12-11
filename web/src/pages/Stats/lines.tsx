// The line charts more than one tab shows, built on the shared LineChart.
import type { SamplePoint } from "../../api/types";
import { percent, power, powerTick, text } from "../../format";
import { t } from "../../i18n";
import { Card } from "../../ui/Card";
import { LineChart, type Series } from "../../ui/charts/LineChart";
import { axis, niceStep } from "../../ui/charts/scale";
import { autoTicks, moment } from "../../ui/charts/zoom";
import { useZoom } from "../../ui/charts/Zoom";
import styles from "./Stats.module.css";

/** One value per sample, null where it's missing. */
export const pick = (samples: SamplePoint[], f: (s: SamplePoint) => number | undefined) => samples.map((s) => f(s) ?? null);
export const timesOf = (samples: { ts: string }[]) => samples.map((s) => Date.parse(s.ts));
export const watts = powerTick;

interface Frame {
  from: number;
  to: number;
  zone: string;
}

/** The time labels and readout time for the stretch shown. */
export const frameProps = ({ from, to, zone }: Frame) => ({ from, to, ticks: autoTicks({ from, to }, zone), when: (at: number) => moment({ from, to }, at, zone) });

/** The frame as given, or the stretch a zoom around shows (the Energy tab's day zooms; the history tabs pass it in already). */
function useZoomedFrame(frame: Frame): Frame {
  const zoom = useZoom();
  return zoom ? { ...frame, from: zoom.view.from, to: zoom.view.to } : frame;
}

/** Charge level: cyan, filled, 0–100 %. */
export function ChargeChart({ samples, ...given }: { samples: SamplePoint[] } & Frame) {
  const frame = useZoomedFrame(given);
  const series: Series[] = [{ key: "soc", label: t("stats.stats_charge_chart"), color: "var(--cyan)", values: pick(samples, (s) => s.soc), fill: true }];
  return (
    <Card title={t("stats.stats_charge_chart")}>
      <LineChart
        label={t("stats.stats_charge_chart")} times={timesOf(samples)} series={series} axis={axis([], 25, { min: 0, max: 100 })}
        tick={percent} value={(v) => percent(v)} {...frameProps(frame)} height={160}
      />
    </Card>
  );
}

/** Power: the battery (+ charging, green), the grid connection (slate) and the backup socket (violet), with the app's hint. */
export function PowerChart({ samples, ...given }: { samples: SamplePoint[] } & Frame) {
  const frame = useZoomedFrame(given);
  const series: Series[] = [
    { key: "battery", label: t("stats.power_battery"), color: "var(--green)", values: pick(samples, (s) => s.batteryW) },
    { key: "grid", label: t("stats.power_grid"), color: "var(--slate)", values: pick(samples, (s) => s.gridW) },
    { key: "backup", label: t("stats.power_backup"), color: "var(--violet)", values: pick(samples, (s) => s.backupW) },
  ];
  const all = series.flatMap((s) => s.values).filter((v): v is number => v !== null);
  const step = niceStep(Math.max(1000, ...all.map(Math.abs)), 3);
  return (
    <Card title={t("stats.power_chart")}>
      <LineChart
        label={t("stats.power_chart")} times={timesOf(samples)} series={series}
        axis={axis([...all, 0], step)} tick={watts} value={(v) => text(power(v))} {...frameProps(frame)}
      />
      <p className={styles.hint}>{t("stats.power_hint")}</p>
    </Card>
  );
}
