import { useEffect, useState } from "react";
import { useNavigate } from "react-router";
import { api } from "../../api/http";
import type { DeviceDetails, Setting, SettingValue } from "../../api/types";
import { applyChange, type Failure } from "../../store/changes";
import { forgetDevice, live, reloadDevices } from "../../store/live";
import { useStore } from "../../store/store";

/** One setting's change: sent through the battery's queue; pending also while the app's change is on its way. */
export function useSettingChange(deviceId: string, setting: Setting) {
  const [busy, setBusy] = useState(false);
  const [failure, setFailure] = useState<Failure | null>(null);

  const send = async (value: SettingValue): Promise<boolean> => {
    setFailure(null);
    setBusy(true);
    const outcome = await applyChange(deviceId, `setting:${setting.id}`, () => api.setSetting(deviceId, setting.id, value));
    setBusy(false);
    if (outcome !== "ok") setFailure(outcome);
    return outcome === "ok";
  };

  return { send, pending: busy || setting.pending !== undefined, failure };
}

/** Setting the battery's clock to the server's time: busy at the button, a failure said there. */
export function useClockSync(deviceId: string) {
  const [busy, setBusy] = useState(false);
  const [failure, setFailure] = useState<Failure | null>(null);
  const sync = async () => {
    setFailure(null);
    setBusy(true);
    const outcome = await applyChange(deviceId, "clock", () => api.syncClock(deviceId));
    setBusy(false);
    if (outcome !== "ok") setFailure(outcome);
  };
  return { sync, busy, failure };
}

/** The battery's details (model, serial, addresses, firmware parts); asked on open and after a reconnect. */
export function useDetails(deviceId: string): DeviceDetails | null {
  const { revision } = useStore(live);
  const [details, setDetails] = useState<DeviceDetails | null>(null);
  useEffect(() => {
    let current = true;
    api.details(deviceId).then((d) => current && setDetails(d)).catch(() => undefined);
    return () => {
      current = false;
    };
  }, [deviceId, revision]);
  return details;
}

/** Renaming (the server's record, shared with the app) and removing the battery from the server. */
export function useBatteryRecord(deviceId: string) {
  const navigate = useNavigate();
  const [busy, setBusy] = useState<"rename" | "remove" | null>(null);
  const [failed, setFailed] = useState<"rename" | "remove" | null>(null);

  const rename = async (name: string): Promise<boolean> => {
    setFailed(null);
    setBusy("rename");
    const ok = await api.rename(deviceId, name).then(() => true, () => false);
    if (ok) await reloadDevices();
    setBusy(null);
    if (!ok) setFailed("rename");
    return ok;
  };

  const remove = async () => {
    setFailed(null);
    setBusy("remove");
    const ok = await api.removeDevice(deviceId).then(() => true, () => false);
    if (!ok) {
      setBusy(null);
      setFailed("remove");
      return;
    }
    forgetDevice(deviceId);
    // The first battery's settings, or the no-battery page.
    navigate("/settings", { replace: true });
    void reloadDevices();
  };

  return { rename, remove, busy, failed };
}
