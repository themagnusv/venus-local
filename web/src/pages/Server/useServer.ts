import { useEffect, useState } from "react";
import { api } from "../../api/http";
import type { CallerActivity, ServerInfo, SetupFinding } from "../../api/types";
import { live } from "../../store/live";
import { useStoreValue } from "../../store/store";

export interface ServerState {
  findings?: SetupFinding[];
  info?: ServerInfo;
  callers?: CallerActivity[];
  /** When the answers came: the relative times are counted from it. */
  at: number;
}

/**
 * The setup check, the server and the batteries' calls, asked again 15 s after each answer (nothing
 * about them comes as an event). A reconnect starts over: what was asked before may be outdated.
 */
export function useServer(): ServerState {
  const revision = useStoreValue(live, (l) => l.revision);
  const [state, setState] = useState<ServerState>({ at: Date.now() });
  useEffect(() => {
    let alive = true;
    let timer: ReturnType<typeof setTimeout> | undefined;
    setState({ at: Date.now() });
    const ask = () => {
      void Promise.allSettled([api.setup(), api.server(), api.activity()]).then(([findings, info, callers]) => {
        if (!alive) return;
        // A failed answer keeps the last good one.
        setState((s) => ({
          findings: findings.status === "fulfilled" ? findings.value : s.findings,
          info: info.status === "fulfilled" ? info.value : s.info,
          callers: callers.status === "fulfilled" ? callers.value : s.callers,
          at: Date.now(),
        }));
        timer = setTimeout(ask, 15_000);
      });
    };
    ask();
    return () => {
      alive = false;
      clearTimeout(timer);
    };
  }, [revision]);
  return state;
}
