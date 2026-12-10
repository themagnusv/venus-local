import { memo, useState } from "react";
import type { BmsReading } from "../../api/types";
import { energy, percent, text } from "../../format";
import { locale, t } from "../../i18n";
import { Card } from "../../ui/Card";
import { LineChart } from "../../ui/charts/LineChart";
import { axis, niceStep } from "../../ui/charts/scale";
import { Segmented } from "../../ui/Segmented";
import { BALANCE_COLOR, BAR_COLOR, cell, limits, pack, summary, type Balance } from "./cells";
import { frameProps, timesOf } from "./lines";
import { Empty, Note, Placeholder, Rows, Tile } from "./parts";
import { useHistory } from "./useStats";
import styles from "./Stats.module.css";

/** A cell bar is full at 50 mV from the average, as the app's. */
const BAR_MV = 50;

const voltsNumber = (mv: number, digits = 3) => new Intl.NumberFormat(locale(), { minimumFractionDigits: digits, maximumFractionDigits: digits }).format(mv / 1000);
const volts = (mv: number, digits = 3) => `${voltsNumber(mv, digits)} V`;
const millivolts = (mv: number) => `${Math.round(mv)} mV`;
const signedMv = (mv: number) => `${mv > 0 ? "+" : mv < 0 ? "−" : ""}${Math.abs(Math.round(mv))} mV`;

const HEADLINE: Record<Balance, "stats.cells_balance_good" | "stats.cells_balance_watch" | "stats.cells_balance_off"> = {
  good: "stats.cells_balance_good",
  watch: "stats.cells_balance_watch",
  off: "stats.cells_balance_off",
};

/** The battery's cells, as the app's page: whether they're in step, each cell, their history, and the BMS. */
export const CellsTab = memo(function CellsTab({ deviceId, zone }: { deviceId: string; zone: string }) {
  const { view, failed } = useHistory(deviceId, true);
  const [show, setShow] = useState<"voltage" | "offset">("voltage");
  if (!view) return failed ? <Empty text={t("stats.hub_failed_title")} /> : <Placeholder />;
  const latest = view.latest;
  if (!latest || latest.cellsMv.length === 0) return <Empty text={t("stats.cells_empty")} />;

  const s = summary(latest.cellsMv);
  const l = limits(latest.soc, latest.currentA);
  const state = pack(s.spread, l);
  // A battery clock ahead of the server's never reads as "in the future".
  const minutes = Math.max(0, Math.round((Date.now() - Date.parse(latest.ts)) / 60_000));
  const history = (view.bms ?? []).filter((b) => b.cellsMv.length > 0);
  const frame = frameProps({ from: view.from, to: view.to, zone });

  return (
    <div className={styles.grid}>
      <div className={styles.main}>
        <Card>
          <div className={styles.balance}>
            <i style={{ background: BALANCE_COLOR[state] }} />
            <div>
              <b>{t(HEADLINE[state])}</b>
              <p>
                {t("stats.cells_balance_detail", Math.round(s.spread))}{" "}
                {t(l.edge ? "stats.cells_limit_edge" : "stats.cells_limit_mid", l.watch)}
              </p>
            </div>
          </div>
        </Card>

        <Card
          title={t("stats.cells_now", latest.cellsMv.length, minutes < 1 ? t("common.just_now") : t("common.minutes_ago", minutes))}
          action={
            <Segmented
              label={t("stats.page_cells")} value={show} onChange={setShow}
              options={[{ value: "voltage", label: t("stats.cells_view_voltage") }, { value: "offset", label: t("stats.cells_view_difference") }]}
            />
          }
        >
          <div className={styles.cellHead}>
            <span>{t("stats.cells_max_short")} · #{s.maxAt} <b>{volts(s.max)}</b></span>
            <span>{t("stats.cells_min_short")} · #{s.minAt} <b>{volts(s.min)}</b></span>
            <span>{t("stats.cells_avg_short")} <b>{volts(s.average)}</b></span>
          </div>
          <div className={styles.cells}>
            {latest.cellsMv.map((mv, i) => {
              const off = mv - s.average;
              const c = cell(off, l);
              const share = Math.max(-1, Math.min(1, off / BAR_MV)) * 50;
              return (
                <div key={i} className={styles.cell} data-state={c}>
                  <span className={styles.cellNo}>
                    {i + 1}
                    {i + 1 === s.maxAt && " ▲"}
                    {i + 1 === s.minAt && " ▼"}
                  </span>
                  <span className={styles.cellValue}>{show === "voltage" ? volts(mv) : signedMv(off)}</span>
                  <span className={styles.cellBar} aria-hidden="true">
                    <i style={{ left: `${Math.min(50, 50 + share)}%`, width: `${Math.abs(share)}%`, background: BAR_COLOR[c] }} />
                  </span>
                </div>
              );
            })}
          </div>
          <p className={styles.hint}>{t("stats.cells_grid_hint")}</p>
        </Card>

        {history.length > 0 && <CellHistory history={history} frame={frame} />}
      </div>

      <div className={styles.side}>
        <div className={styles.tiles}>
          <Tile label={t("stats.cells_spread")} value={{ value: String(Math.round(s.spread)), unit: "mV" }} color={BALANCE_COLOR[state]} />
          <Tile
            label={t("stats.cells_pack")} color="var(--slate)"
            value={latest.voltageV === undefined ? null : { value: voltsNumber(latest.voltageV * 1000, 2), unit: "V" }}
          />
        </div>
        <Card title={t("stats.cells_bms")}>
          <Rows rows={bmsRows(latest, s.average)} />
        </Card>
        <Note>{t("stats.cells_explain")}</Note>
      </div>
    </div>
  );
});

function bmsRows(b: BmsReading, averageMv: number): [string, string | null][] {
  const amps = (v: number) => `${new Intl.NumberFormat(locale(), { maximumFractionDigits: 1, minimumFractionDigits: 1 }).format(v)} A`;
  return [
    [t("stats.cells_soc"), b.soc === undefined ? null : percent(b.soc)],
    [t("stats.cells_current"), b.currentA === undefined ? null : amps(b.currentA)],
    [t("stats.cells_charge_voltage"), b.chargeVoltageV === undefined ? null : volts(b.chargeVoltageV * 1000, 1)],
    [t("stats.cells_capacity"), b.capacityWh === undefined ? null : text(energy(b.capacityWh))],
    [t("stats.cells_average"), volts(averageMv)],
    ...(b.errorCode ? [[t("stats.cells_error"), String(b.errorCode)] as [string, string]] : []),
    ...(b.warningCode ? [[t("stats.cells_warning"), String(b.warningCode)] as [string, string]] : []),
  ];
}

/** The cells over the window: highest and lowest, the difference (guide at the mid-range limit), the current. */
function CellHistory({ history, frame }: { history: BmsReading[]; frame: ReturnType<typeof frameProps> }) {
  const times = timesOf(history);
  const high = history.map((b) => Math.max(...b.cellsMv));
  const low = history.map((b) => Math.min(...b.cellsMv));
  const spread = history.map((b) => Math.max(...b.cellsMv) - Math.min(...b.cellsMv));
  const current = history.map((b) => b.currentA ?? null);
  const voltsStep = niceStep(Math.max(...high) - Math.min(...low), 3);
  const amps = current.filter((v): v is number => v !== null);
  return (
    <>
      <Card title={t("stats.cells_range_chart")}>
        <LineChart
          label={t("stats.cells_range_chart")} times={times} axis={axis([...high, ...low], voltsStep)} tick={(v) => volts(v)} value={(v) => volts(v)} {...frame}
          series={[
            { key: "high", label: t("stats.cells_highest"), color: "var(--slate)", values: high },
            { key: "low", label: t("stats.cells_lowest"), color: "var(--violet)", values: low },
          ]}
        />
      </Card>
      <Card title={t("stats.cells_spread_chart")}>
        <LineChart
          label={t("stats.cells_spread_chart")} times={times} axis={axis([...spread, 100], niceStep(Math.max(100, ...spread), 3), { min: 0 })} guides={[100]}
          tick={millivolts} value={millivolts} {...frame} height={160}
          series={[{ key: "spread", label: t("stats.cells_spread"), color: "var(--violet)", values: spread, fill: true }]}
        />
      </Card>
      {amps.length > 0 && (
        <Card title={t("stats.cells_current_chart")}>
          <LineChart
            label={t("stats.cells_current_chart")} times={times} axis={axis([...amps, 0], niceStep(Math.max(5, ...amps.map(Math.abs)), 3))}
            tick={(v) => `${v} A`} value={(v) => `${new Intl.NumberFormat(locale(), { maximumFractionDigits: 1 }).format(v)} A`} {...frame} height={160}
            series={[{ key: "current", label: t("stats.cells_current"), color: "var(--slate)", values: current }]}
          />
        </Card>
      )}
    </>
  );
}
