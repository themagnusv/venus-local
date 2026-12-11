import { memo } from "react";
import type { BmsReading, SamplePoint } from "../../api/types";
import { temperature, text } from "../../format";
import { t } from "../../i18n";
import { Card } from "../../ui/Card";
import { LineChart, type Series } from "../../ui/charts/LineChart";
import { axis } from "../../ui/charts/scale";
import { frameProps, pick, timesOf } from "./lines";
import { Empty, Note, Placeholder, Rows, Tile } from "./parts";
import { useHistory } from "./useStats";
import styles from "./Stats.module.css";

/** BMS readings come every 5 minutes; gaps up to 15 minutes are joined, as the app does. */
const JOIN_MS = 15 * 60_000;

/** A BMS value at each sample's time: the nearest reading within the join window, else a gap. */
function alongSamples(samples: SamplePoint[], bms: BmsReading[], f: (b: BmsReading) => number | undefined): (number | null)[] {
  const readings = bms.map((b) => ({ t: Date.parse(b.ts), v: f(b) })).filter((r): r is { t: number; v: number } => r.v !== undefined);
  return samples.map((s) => {
    const at = Date.parse(s.ts);
    let best: { t: number; v: number } | null = null;
    for (const r of readings) if (Math.abs(r.t - at) <= JOIN_MS && (!best || Math.abs(r.t - at) < Math.abs(best.t - at))) best = r;
    return best?.v ?? null;
  });
}

const celsius = (v: number) => text(temperature(v));

/** Temperatures over the window, as the app's page: cells and power switches now, the chart, lowest / average / highest, the sensors. */
export const TemperatureTab = memo(function TemperatureTab({ deviceId, zone, online }: { deviceId: string; zone: string; online: boolean }) {
  const { view, failed } = useHistory(deviceId, true);
  if (!view) return failed ? <Empty text={t("stats.hub_failed_title")} /> : <Placeholder />;
  // The figures describe the stretch shown.
  const cells = view.visible.map((s) => s.temperatureC).filter((v): v is number => v !== undefined);
  if (cells.length === 0 && !view.bms?.length) return <Empty />;
  // "Now" values only while the battery answers; the history stays.
  const latest = online ? view.latest : null;
  const series: Series[] = [
    { key: "cells", label: t("stats.temp_battery"), color: "var(--amber)", values: pick(view.samples, (s) => s.temperatureC), fill: true },
    ...(view.bms?.length
      ? [
          { key: "mosfet", label: t("stats.temp_mosfet"), color: "var(--violet)", values: alongSamples(view.samples, view.bms, (b) => b.mosfetTempC) },
          { key: "bms", label: t("stats.temp_bms"), color: "var(--slate)", values: alongSamples(view.samples, view.bms, (b) => b.bmsTempC) },
        ]
      : []),
  ];
  const all = series.flatMap((s) => s.values).filter((v): v is number => v !== null);
  const warmestCell = latest?.cellTempsC.length ? Math.max(...latest.cellTempsC) : latest?.bmsTempC;

  return (
    <div className={styles.grid}>
      <div className={styles.main}>
        <Card title={t("stats.temp_chart")}>
          <LineChart
            label={t("stats.temp_chart")} times={timesOf(view.samples)} series={series} axis={axis(all, 5)}
            tick={(v) => `${v < 0 ? "−" : ""}${Math.abs(v)} °C`} value={celsius} {...frameProps({ from: view.from, to: view.to, zone })}
          />
        </Card>
      </div>
      <div className={styles.side}>
        <div className={styles.tiles}>
          <Tile label={t("stats.temp_cells")} color="var(--amber)" value={!online ? null : warmestCell === undefined ? (cells.length ? temperature(cells.at(-1)!) : null) : temperature(warmestCell)} />
          <Tile label={t("stats.temp_mosfet")} color="var(--violet)" value={latest?.mosfetTempC === undefined ? null : temperature(latest.mosfetTempC)} />
        </div>
        {cells.length > 0 && (
          <Card>
            <Rows
              rows={[
                [t("stats.temp_lowest"), celsius(Math.min(...cells))],
                [t("stats.temp_average"), celsius(cells.reduce((a, b) => a + b, 0) / cells.length)],
                [t("stats.temp_highest"), celsius(Math.max(...cells))],
              ]}
            />
          </Card>
        )}
        {latest && latest.cellTempsC.length > 0 && (
          <Card title={t("stats.temp_sensors")}>
            <Rows
              rows={[
                ...latest.cellTempsC.map((v, i): [string, string] => [t("stats.temp_sensor", i + 1), celsius(v)]),
                ...(latest.bmsTempC !== undefined ? [[t("stats.temp_bms"), celsius(latest.bmsTempC)] as [string, string]] : []),
                ...(latest.mosfetTempC !== undefined ? [[t("stats.temp_mosfet"), celsius(latest.mosfetTempC)] as [string, string]] : []),
              ]}
            />
          </Card>
        )}
        <Note>{t("stats.temp_explain")}</Note>
      </div>
    </div>
  );
});
