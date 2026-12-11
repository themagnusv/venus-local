import type { CSSProperties } from "react";
import type { Device } from "../../api/types";
import { energy, percent, timeLeft } from "../../format";
import { t } from "../../i18n";
import { activityColor, activityLabel, flow, liveStatus, reserveOf } from "../../ui/activity";
import { Icon } from "../../ui/Icon";
import { ChargeRing } from "../../ui/ChargeRing";
import { useCountUp } from "../../ui/motion";
import styles from "./RingCard.module.css";

/** How the battery is now: the ring, what's stored, what it's doing and how long that lasts; [stale] stills the tick. */
export function RingCard({ device, stale }: { device: Device; stale: boolean }) {
  const live = liveStatus(device);
  const color = activityColor(device);
  const reserve = reserveOf(live);
  const kwh = useCountUp(live?.storedWh ?? null);
  const capacity = live?.capacityWh ? energy(live.capacityWh) : null;
  const left = timeLeft(live?.timeLeft);
  const dir = flow(live?.activity);

  return (
    <section className={styles.card} aria-label={device.name} style={{ "--act": color } as CSSProperties}>
      <div className={styles.head}>
        <span>
          {device.name} · {device.model}
        </span>
        <span className={device.online ? styles.online : styles.offline}>
          <span className={styles.dot} />
          {t(device.online ? "devices.devices_online" : "devices.devices_offline")}
        </span>
      </div>
      <ChargeRing soc={live ? live.soc : null} color={color} reserve={live ? reserve : null} flow={stale ? 0 : dir}>
        {live && kwh !== null ? (
          <>
            <div className={styles.kwh}>
              {energy(kwh).value}
              <span className={styles.unit}>{energy(live.storedWh ?? 0).unit}</span>
            </div>
            {capacity && <div className={styles.of}>{t("dashboard.dashboard_of_capacity", capacity.value)}</div>}
          </>
        ) : (
          <div className={`${styles.kwh} ${styles.none}`}>{live ? percent(live.soc) : "—"}</div>
        )}
      </ChargeRing>
      {live && (
        <div className={styles.status}>
          <div className={styles.what}>
            {dir !== 0 && <Icon name={dir > 0 ? "charge" : "supply"} size={20} />}
            {activityLabel(device)} {percent(live.soc)}
          </div>
          {left && <div className={styles.when}>{left}</div>}
        </div>
      )}
    </section>
  );
}
