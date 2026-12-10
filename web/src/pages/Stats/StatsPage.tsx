import { useEffect, useRef } from "react";
import { useSearchParams } from "react-router";
import type { Device } from "../../api/types";
import { t, type Key } from "../../i18n";
import { BatteryPage } from "../../shell/BatteryPage";
import { live } from "../../store/live";
import { useStore } from "../../store/store";
import { RangePresets, ZoomControls, ZoomProvider } from "../../ui/charts/Zoom";
import { Segmented } from "../../ui/Segmented";
import { CellsTab } from "./CellsTab";
import { EnergyTab } from "./EnergyTab";
import { EventsTab } from "./EventsTab";
import { WINDOWS, type Window } from "./history";
import { PowerTab } from "./PowerTab";
import { SignalTab } from "./SignalTab";
import { TemperatureTab } from "./TemperatureTab";
import { Placeholder } from "./parts";
import styles from "./Stats.module.css";

type Tab = "energy" | "power" | "temperature" | "cells" | "signal" | "events";
const TABS: { tab: Tab; label: Key }[] = [
  { tab: "energy", label: "stats.page_energy" },
  { tab: "power", label: "stats.page_power" },
  { tab: "temperature", label: "stats.page_temperature" },
  { tab: "cells", label: "stats.page_cells" },
  { tab: "signal", label: "stats.page_signal" },
  { tab: "events", label: "stats.page_events" },
];
const WINDOW_LABELS: { value: Window; label: Key }[] = [
  { value: "day", label: "stats.range_day" },
  { value: "week", label: "stats.range_week" },
  { value: "month", label: "stats.range_month" },
];

/** `/stats` and `/b/{id}/stats`: the battery's history as the app's Statistics, one tab at a time (in the address). */
export function StatsPage() {
  return (
    <BatteryPage page="/stats" skeleton={<Placeholder height={480} />}>
      {(device, stale) => <Stats device={device} stale={stale} />}
    </BatteryPage>
  );
}

function Stats({ device, stale }: { device: Device; stale: boolean }) {
  const { zone } = useStore(live);
  const [params, setParams] = useSearchParams();
  const tab = (TABS.find((x) => x.tab === params.get("tab"))?.tab ?? "energy") as Tab;
  const window = (WINDOW_LABELS.find((x) => x.value === params.get("range"))?.value ?? "day") as Window;
  const set = (key: string, value: string) =>
    setParams((p) => {
      const next = new URLSearchParams(p);
      next.set(key, value);
      return next;
    }, { replace: true });

  const history = tab !== "energy" && tab !== "events";

  // On a phone the tabs scroll sideways: the chosen one is always in view.
  const tabs = useRef<HTMLDivElement>(null);
  useEffect(() => {
    tabs.current?.querySelector<HTMLElement>('[aria-pressed="true"]')?.scrollIntoView({ inline: "nearest", block: "nearest" });
  }, [tab]);

  // One zoom per tab and range: the tab's charts show the same stretch and move together.
  return (
    <ZoomProvider key={tab} hours={WINDOWS[window].hours}>
    <div className={styles.page}>
      <div className={styles.bar}>
        <div ref={tabs} className={styles.tabs}>
          <Segmented label={t("stats.stats_title")} value={tab} onChange={(v) => set("tab", v)} options={TABS.map((x) => ({ value: x.tab, label: t(x.label) }))} />
        </div>
        {history && (
          <div className={styles.rangeBar}>
            <ZoomControls />
            <RangePresets options={WINDOW_LABELS.map((x) => ({ value: x.value, hours: WINDOWS[x.value].hours, label: t(x.label) }))} onPick={(v) => set("range", v)} />
          </div>
        )}
      </div>
      {tab === "energy" && <EnergyTab deviceId={device.id} zone={zone} />}
      {tab === "power" && <PowerTab deviceId={device.id} zone={zone} />}
      {tab === "temperature" && <TemperatureTab deviceId={device.id} zone={zone} online={device.online && !stale} />}
      {tab === "cells" && <CellsTab deviceId={device.id} zone={zone} />}
      {tab === "signal" && <SignalTab deviceId={device.id} zone={zone} />}
      {tab === "events" && <EventsTab deviceId={device.id} zone={zone} />}
    </div>
    </ZoomProvider>
  );
}
