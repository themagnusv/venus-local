import { useEffect, useRef, useState } from "react";
import type { Device } from "../../api/types";
import { signal } from "../../format";
import { t, type Key } from "../../i18n";
import { Button } from "../../ui/Button";
import { Card } from "../../ui/Card";
import { FailureText } from "../../ui/FailureText";
import { useBatteryRecord, useDetails } from "./useSettings";
import styles from "./Settings.module.css";

/** The app's name limit. */
const MAX_NAME = 40;

const ROWS: { key: "SerialNumber" | "WifiNetwork" | "WifiSignal" | "IpAddress" | "BluetoothAddress" | "WifiMac"; label: Key }[] = [
  { key: "SerialNumber", label: "settings.details_serial" },
  { key: "WifiNetwork", label: "settings.details_network" },
  { key: "WifiSignal", label: "settings.details_signal" },
  { key: "IpAddress", label: "settings.details_ip" },
  { key: "BluetoothAddress", label: "settings.details_bt" },
  { key: "WifiMac", label: "settings.details_wifi_mac" },
];

/** "-64 dBm" as the app's word for the signal. */
const signalText = (v: string) => {
  const dbm = Number.parseInt(v, 10);
  return Number.isFinite(dbm) ? signal(dbm) : v;
};

/** Read from the battery as it answers, so not shown while it doesn't. */
const LIVE = new Set(["WifiSignal", "IpAddress"]);

/**
 * The battery itself: its name (renamed here and in the app), what it is, its firmware, and removing
 * it from the server. [live]: the battery answers (its signal and address are current); [serverUp]:
 * renaming and removing can work.
 */
export function BatteryCard({ device, live, serverUp }: { device: Device; live: boolean; serverUp: boolean }) {
  const details = useDetails(device.id);
  const { rename, remove, busy, failed } = useBatteryRecord(device.id);
  const [naming, setNaming] = useState<string | null>(null);
  const [removing, setRemoving] = useState(false);
  const name = naming?.trim() ?? "";
  const removeButton = useRef<HTMLButtonElement>(null);
  const wasRemoving = useRef(false);

  // Cancelling the question puts the focus back on Remove.
  useEffect(() => {
    if (removing) wasRemoving.current = true;
    else if (wasRemoving.current) {
      wasRemoving.current = false;
      removeButton.current?.focus();
    }
  }, [removing]);

  const save = async () => {
    if (await rename(name)) setNaming(null);
  };

  return (
    <Card className={styles.battery} label={t("settings.details_title")}>
      {naming === null ? (
        <div className={styles.nameRow}>
          <h2>{device.name}</h2>
          {serverUp && <Button variant="ghost" onClick={() => setNaming(device.name)}>{t("devices.devices_rename")}</Button>}
        </div>
      ) : (
        <form className={styles.rename} onSubmit={(e) => (e.preventDefault(), name && busy === null && void save())} onKeyDown={(e) => e.key === "Escape" && busy === null && setNaming(null)}>
          <label className={styles.fieldLabel}>
            {t("devices.devices_name")}
            <input className={styles.field} value={naming} maxLength={MAX_NAME} autoFocus onChange={(e) => setNaming(e.target.value)} />
          </label>
          <div className={styles.actions}>
            <Button type="submit" disabled={!name || name === device.name} busy={busy === "rename" ? t("devices.devices_rename") : undefined}>{t("settings.save")}</Button>
            <Button variant="quiet" disabled={busy !== null} onClick={() => setNaming(null)}>{t("settings.cancel")}</Button>
          </div>
          {failed === "rename" && <FailureText outcome="failed" failed="common.change_failed" />}
        </form>
      )}

      <dl className={styles.details}>
        <div>
          <dt>{t("settings.details_model")}</dt>
          <dd>{device.model}</dd>
        </div>
        {ROWS.map(({ key, label }) => {
          const v = LIVE.has(key) && !live ? undefined : details?.properties[key];
          return v ? (
            <div key={key}>
              <dt>{t(label)}</dt>
              <dd>{key === "WifiSignal" ? signalText(v) : v}</dd>
            </div>
          ) : null;
        })}
      </dl>

      {details && details.firmware.length > 0 && (
        <>
          <h3 className={styles.subhead}>{t("settings.details_firmware")}</h3>
          <dl className={styles.details}>
            {details.firmware.map((p) => (
              <div key={p.part}>
                <dt>{p.part}</dt>
                <dd>{p.version}</dd>
              </div>
            ))}
          </dl>
        </>
      )}

      {serverUp && (
      <div className={styles.removeArea}>
        {removing ? (
          <div className={styles.panel} role="group" aria-label={t("devices.devices_remove_title", device.name)} onKeyDown={(e) => e.key === "Escape" && busy === null && setRemoving(false)}>
            <b>{t("devices.devices_remove_title", device.name)}</b>
            <p>{t("remove.body")}</p>
            <div className={styles.actions}>
              <Button variant="danger" busy={busy === "remove" ? t("devices.devices_remove") : undefined} onClick={() => void remove()}>
                {t("devices.devices_remove")}
              </Button>
              <Button variant="quiet" autoFocus disabled={busy !== null} onClick={() => setRemoving(false)}>{t("settings.cancel")}</Button>
            </div>
            {failed === "remove" && <FailureText outcome="failed" failed="common.change_failed" />}
          </div>
        ) : (
          <Button ref={removeButton} variant="danger" onClick={() => setRemoving(true)}>{t("devices.devices_remove")}</Button>
        )}
      </div>
      )}
    </Card>
  );
}
