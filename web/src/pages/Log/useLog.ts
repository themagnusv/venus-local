import { useEffect, useState } from "react";
import { api } from "../../api/http";
import { merge, type Shown } from "./log";

const EVERY = 2_000;
const PAGE = 500;

interface LogState {
  lines: Shown[];
  failed: boolean;
  loaded: boolean;
}

/**
 * The server's live log, asked again 2 s after each answer while the tab is visible (the server
 * doesn't push it), at once while it has more than a page waiting and when the tab comes back; the
 * newest 3000 lines. [failed]: the last ask didn't work (the lines stay).
 */
export function useLog(): LogState {
  const [state, setState] = useState<LogState>({ lines: [], failed: false, loaded: false });
  useEffect(() => {
    let alive = true;
    let after = 0;
    let timer: ReturnType<typeof setTimeout> | undefined;
    let asking = false;
    const next = (ms: number) => {
      clearTimeout(timer);
      timer = setTimeout(ask, ms);
    };
    function ask() {
      if (asking) return;
      if (document.visibilityState === "hidden") return next(EVERY);
      asking = true;
      api.log(after, PAGE).then(
        (page) => {
          asking = false;
          if (!alive) return;
          after = page.next;
          // Nothing new and nothing to say: the same state, so the list isn't drawn again.
          setState((s) => {
            const lines = merge(s.lines, page.lines);
            return lines === s.lines && !s.failed && s.loaded ? s : { lines, failed: false, loaded: true };
          });
          next(page.lines.length === PAGE ? 0 : EVERY);
        },
        () => {
          asking = false;
          if (!alive) return;
          setState((s) => (s.failed ? s : { ...s, failed: true }));
          next(EVERY);
        },
      );
    }
    const onVisible = () => {
      if (document.visibilityState === "visible") {
        clearTimeout(timer);
        ask();
      }
    };
    document.addEventListener("visibilitychange", onVisible);
    ask();
    return () => {
      alive = false;
      clearTimeout(timer);
      document.removeEventListener("visibilitychange", onVisible);
    };
  }, []);
  return state;
}
