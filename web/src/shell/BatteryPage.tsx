import type { ReactNode } from "react";
import { Navigate, useParams } from "react-router";
import type { Device } from "../api/types";
import { NoBattery } from "../pages/Dashboard/NoBattery";
import { live } from "../store/live";
import { useStore } from "../store/store";
import { BatteryStrip } from "./BatteryStrip";
import { ConnectionBanner } from "./ConnectionBanner";
import styles from "./BatteryPage.module.css";

/** A battery's page: its path after `/b/{id}` (`""` the dashboard, `"/mode"`, `"/settings"`). */
export type Page = "" | "/mode" | "/stats" | "/settings";

/** The path of [page] for battery [id]; the first battery's pages also live without the id. */
export const pagePath = (page: Page, id?: string) => (id ? `/b/${id}${page}` : page || "/");

/**
 * What every battery page shares: waiting for the list, the server out of reach, no battery yet, an
 * unknown id; then the banner while the server can't be reached, the battery strip (dimmed with the
 * page) and the page for the chosen battery, told whether its values may be old ([stale]).
 */
export function BatteryPage({ page, skeleton, children }: { page: Page; skeleton: ReactNode; children: (device: Device, stale: boolean) => ReactNode }) {
  const { id } = useParams();
  const state = useStore(live);

  if (state.phase === "loading") return skeleton;
  if (state.phase === "unreachable") return <ConnectionBanner />;
  if (state.devices.length === 0) return <NoBattery />;
  const device = id ? state.devices.find((d) => d.id === id) : state.devices[0];
  if (!device) return <Navigate to={pagePath(page)} replace />;
  const stale = state.connection === "down";

  return (
    <>
      {stale && <ConnectionBanner />}
      <div className={stale ? styles.stale : undefined}>
        <BatteryStrip devices={state.devices} selected={device.id} page={page} />
      </div>
      <div key={device.id} className={stale ? styles.stale : styles.page}>
        {children(device, stale)}
      </div>
    </>
  );
}
