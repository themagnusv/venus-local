import { memo, useMemo, useState } from "react";
import type { Period } from "../../api/types";
import { energy } from "../../format";
import { t } from "../../i18n";
import { Card } from "../../ui/Card";
import { Icon } from "../../ui/Icon";
import { MirroredBars } from "../../ui/charts/MirroredBars";
import { Segmented } from "../../ui/Segmented";
import { atLatest, labelEvery, shift, slots, title, today } from "./energy";
import { ZoomControls, ZoomProvider } from "../../ui/charts/Zoom";
import { ChargeChart, PowerChart } from "./lines";
import { Empty, Placeholder, Rows, Tile } from "./parts";
import { useEnergy } from "./useStats";
import styles from "./Stats.module.css";

const PERIODS: { value: Period; label: "stats.stats_day" | "stats.stats_month" | "stats.stats_year" | "stats.stats_total" }[] = [
  { value: "day", label: "stats.stats_day" },
  { value: "month", label: "stats.stats_month" },
  { value: "year", label: "stats.stats_year" },
  { value: "total", label: "stats.stats_total" },
];

/** Energy per hour, day, month or year (above charged, below delivered), as the app's Energy page. */
export const EnergyTab = memo(function EnergyTab({ deviceId, zone }: { deviceId: string; zone: string }) {
  const now = today(zone);
  const [period, setPeriod] = useState<Period>("day");
  const [date, setDate] = useState(now);
  const { view, failed } = useEnergy(deviceId, period, date, atLatest(period, date, now));
  // As the app: never a period after today.
  const step = (n: number) => setDate((d) => {
    const next = shift(period, d, n);
    return next > now ? now : next;
  });
  // As the app: a new period starts from today.
  const choose = (p: Period) => (setPeriod(p), setDate(now));
  const shown = view?.energy;
  const bars = useMemo(() => (view ? slots(view.period, view.date, view.energy.buckets, zone) : []), [view, zone]);
  const toBackup = shown?.buckets.reduce((a, b) => a + b.backupWh, 0) ?? 0;
  const toGrid = shown?.buckets.reduce((a, b) => a + b.gridOutWh, 0) ?? 0;

  return (
    <div className={styles.stack}>
      <div className={styles.periodBar}>
        <Segmented label={t("stats.stats_energy_chart")} value={period} onChange={choose} options={PERIODS.map((p) => ({ value: p.value, label: t(p.label) }))} />
        {period !== "total" && (
          <div className={styles.stepper}>
            <button type="button" aria-label={t("stats.stats_previous")} onClick={() => step(-1)}>
              <Icon name="chev" className={styles.back} />
            </button>
            <span>{title(period, date)}</span>
            <button type="button" aria-label={t("stats.stats_next")} disabled={atLatest(period, date, now)} onClick={() => step(1)}>
              <Icon name="chev" className={styles.forward} />
            </button>
          </div>
        )}
      </div>

      {!view ? (
        failed ? <Empty text={t("stats.hub_failed_title")} /> : <Placeholder />
      ) : (
        <div className={styles.grid}>
          <div className={styles.main}>
            <Card title={t("stats.stats_energy_chart")}>
              {shown!.buckets.length === 0 ? (
                <Empty />
              ) : (
                <MirroredBars
                  label={t("stats.stats_energy_chart")} slots={bars} every={labelEvery[view.period]}
                  up={{ label: t("stats.stats_charged"), color: "var(--green)" }}
                  down={{ label: t("stats.stats_delivered"), color: "var(--amber)" }}
                />
              )}
              <p className={styles.hint}>{t("stats.stats_chart_hint")}</p>
            </Card>
            {view.samples && view.samples.length > 0 && (
              // The day's two lines zoom together.
              <ZoomProvider key={shown!.from} bounds={{ from: Date.parse(shown!.from), to: Date.parse(shown!.to) }}>
                <div className={styles.zoomRow}>
                  <ZoomControls />
                </div>
                <ChargeChart samples={view.samples} from={Date.parse(shown!.from)} to={Date.parse(shown!.to)} zone={zone} />
                <PowerChart samples={view.samples} from={Date.parse(shown!.from)} to={Date.parse(shown!.to)} zone={zone} />
              </ZoomProvider>
            )}
          </div>
          <div className={styles.side}>
            <div className={styles.tiles}>
              <Tile label={t("stats.stats_charged")} value={energy(shown!.gridInWh)} color="var(--green)" />
              <Tile label={t("stats.stats_delivered")} value={energy(shown!.deliveredWh)} color="var(--amber)" />
            </div>
            {shown!.deliveredWh > 0 && (
              <Card title={t("stats.stats_where_title")}>
                <Rows
                  rows={[
                    [t("stats.stats_to_backup"), `${energy(toBackup).value} ${energy(toBackup).unit}`],
                    [t("stats.stats_to_grid"), `${energy(toGrid).value} ${energy(toGrid).unit}`],
                  ]}
                />
              </Card>
            )}
          </div>
        </div>
      )}
    </div>
  );
});
