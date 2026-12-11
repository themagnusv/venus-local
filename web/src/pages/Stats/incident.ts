import type { Incident } from "../../api/types";

/** What the page says about a battery failure: when (from its id, the UTC time as a folder name) and whether the battery restarted. */
export interface Failure {
  id: string;
  at: string;
  restarted: boolean;
  summary: string;
}

/** `2026-11-14T10-00-00` → `2026-11-14T10:00:00Z`; the summary's `**Restarted:** yes` line says it restarted. */
export function failureOf(incident: Incident): Failure {
  const m = /^(\d{4}-\d{2}-\d{2})T(\d{2})-(\d{2})-(\d{2})/.exec(incident.id);
  const at = m ? `${m[1]}T${m[2]}:${m[3]}:${m[4]}Z` : incident.id;
  return { id: incident.id, at, restarted: /^\*\*Restarted:\*\*\s*yes/im.test(incident.summary), summary: incident.summary };
}
