import { useEffect, useState } from "react";
import { api } from "../../api/http";
import type { SetupFinding } from "../../api/types";
import { reloadDevices } from "../../store/live";

/** While no battery has reached the server: its setup check, and the device list asked for again, every 15 s. */
export function useSetup(): SetupFinding[] {
  const [findings, setFindings] = useState<SetupFinding[]>([]);
  useEffect(() => {
    const ask = () => {
      void api.setup().then(setFindings).catch(() => undefined);
      void reloadDevices();
    };
    ask();
    const every = setInterval(ask, 15_000);
    return () => clearInterval(every);
  }, []);
  return findings;
}
