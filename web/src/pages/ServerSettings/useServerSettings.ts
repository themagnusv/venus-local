import { useEffect, useState } from "react";
import { api } from "../../api/http";
import type { ServerInfo, ServerSettings, Session } from "../../api/types";
import { live } from "../../store/live";
import { useStoreValue } from "../../store/store";

export interface ServerSettingsState {
  session?: Session;
  /** Null when the server has none to change (the stand-in cloud is off, so no raw logs). */
  settings?: ServerSettings | null;
  info?: ServerInfo;
  /** Replaces the settings after a change the server confirmed. */
  setSettings: (s: ServerSettings) => void;
}

/** What the server settings page shows: the password's state, the settings, the version and sizes; again after a reconnect. */
export function useServerSettings(): ServerSettingsState {
  const revision = useStoreValue(live, (l) => l.revision);
  const [session, setSession] = useState<Session>();
  const [settings, setSettings] = useState<ServerSettings | null>();
  const [info, setInfo] = useState<ServerInfo>();
  useEffect(() => {
    let alive = true;
    void api.session().then((s) => alive && setSession(s), () => undefined);
    void api.serverSettings().then((s) => alive && setSettings(s), () => alive && setSettings(null));
    void api.server().then((s) => alive && setInfo(s), () => undefined);
    return () => {
      alive = false;
    };
  }, [revision]);
  return { session, settings, info, setSettings };
}
