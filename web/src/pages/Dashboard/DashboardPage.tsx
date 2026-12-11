import { useState, type CSSProperties } from "react";
import type { Device } from "../../api/types";
import { BatteryPage } from "../../shell/BatteryPage";
import { activityColor } from "../../ui/activity";
import { ZoomProvider } from "../../ui/charts/Zoom";
import { ChargeChart } from "./ChargeChart";
import { EventsCard } from "./EventsCard";
import { ModeCard } from "./ModeCard";
import { RingCard } from "./RingCard";
import { TodayCard } from "./TodayCard";
import { useDashboard } from "./useDashboard";
import styles from "./DashboardPage.module.css";

/** `/` shows the first battery, `/b/{id}` a chosen one. */
export function DashboardPage() {
  return (
    <BatteryPage page="" skeleton={<Skeleton />}>
      {(device, stale) => <Dashboard device={device} stale={stale} />}
    </BatteryPage>
  );
}

/** The day by default; the chart zooms and scrolls through the history, and its data follows. */
function Dashboard(props: { device: Device; stale: boolean }) {
  return (
    <ZoomProvider hours={24}>
      <DashboardGrid {...props} />
    </ZoomProvider>
  );
}

function DashboardGrid({ device, stale }: { device: Device; stale: boolean }) {
  const { history, events, newest, points, today, settings, zone } = useDashboard(device.id);
  const [hot, setHot] = useState<number | null>(null);
  return (
    <div className={styles.grid} style={{ "--act": activityColor(device) } as CSSProperties}>
      <RingCard device={device} stale={stale} />
      <ChargeChart device={device} stale={stale} history={history} events={events} points={points} zone={zone} hot={hot} onHot={setHot} />
      <TodayCard device={device} today={today} />
      <ModeCard device={device} settings={settings} />
      <EventsCard events={newest} zone={zone} hot={hot} onHot={setHot} />
    </div>
  );
}

function Skeleton() {
  return (
    <div className={styles.grid} aria-busy="true">
      <div className={`${styles.block} ${styles.tall}`} />
      <div className={`${styles.block} ${styles.wide}`} />
      <div className={styles.block} />
      <div className={styles.block} />
      <div className={styles.block} />
    </div>
  );
}
