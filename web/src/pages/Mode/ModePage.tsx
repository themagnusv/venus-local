import { useEffect } from "react";
import type { Device } from "../../api/types";
import { BatteryPage } from "../../shell/BatteryPage";
import { live, loadSettings } from "../../store/live";
import { useStore } from "../../store/store";
import { liveStatus } from "../../ui/activity";
import { ModeCards } from "./ModeCards";
import { ScheduleCard } from "./Schedule";
import { useModeSwitch } from "./useModeChanges";
import { useSchedule } from "./useSchedule";
import styles from "./Mode.module.css";

/** `/mode` for the first battery, `/b/{id}/mode` for a chosen one: the modes, and Manual's schedule. */
export function ModePage() {
  return (
    <BatteryPage page="/mode" skeleton={<Skeleton />}>
      {(device, stale) => <Mode device={device} stale={stale} />}
    </BatteryPage>
  );
}

function Mode({ device, stale }: { device: Device; stale: boolean }) {
  const { revision, settings, zone } = useStore(live);
  const modeSwitch = useModeSwitch(device);
  // Changes need the battery to answer and the server to be there.
  const status = liveStatus(device);
  const canChange = status !== null && !stale;
  // As the app: the rules show while Manual is the mode; they're the battery's live data. An offline
  // battery's last rules aren't shown, so an edit open at that moment closes.
  const manual = status?.mode === "Manual";
  const { schedule, failed, reload } = useSchedule(device.id, manual);

  useEffect(() => void loadSettings(device.id), [device.id, revision]);

  return (
    <div className={styles.page}>
      <ModeCards device={device} settings={settings[device.id] ?? null} canChange={canChange} modeSwitch={modeSwitch} />
      {manual && (
        <ScheduleCard
          deviceId={device.id} schedule={schedule} failed={failed} reload={reload} zone={zone}
          // Nothing changes under a mode switch.
          canChange={canChange && modeSwitch.switching === null}
        />
      )}
    </div>
  );
}

function Skeleton() {
  return (
    <div className={styles.page} aria-busy="true">
      <div className={styles.modes}>
        <div className={styles.placeholder} />
        <div className={styles.placeholder} />
      </div>
      <div className={`${styles.placeholder} ${styles.tall}`} />
    </div>
  );
}
