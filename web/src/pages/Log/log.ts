import type { LogLine } from "../../api/types";

export type Source = "mqtt" | "cloud" | "server";
export const SOURCES: Source[] = ["mqtt", "cloud", "server"];

/** A line as the page shows it: the short text in the list, the whole line when opened. */
export interface Shown {
  key: string;
  ts: string;
  source: Source;
  /** MQTT only: a request to the battery or its answer (the topic's third part, App or device). */
  direction?: "to" | "from";
  text: string;
  full: string;
  /** [full] in lower case, for the search. */
  lower: string;
}

/** The server's sources as the page's three: mqtt, http (the stand-in cloud), the rest the server's own. */
const sourceOf = (source: string): Source => (source === "mqtt" ? "mqtt" : source === "http" ? "cloud" : "server");

/** MQTT lines ("mqtt   <topic> <payload>") read as their payload with a direction, as the app's. */
export function describe(line: LogLine): Shown {
  const source = sourceOf(line.source);
  const base = { key: `${line.seq}/${line.ts}`, ts: line.ts, source, full: line.text, lower: line.text.toLowerCase() };
  if (source === "server") return { ...base, text: line.text.replace(/^hub:\s*/, "") };
  if (source !== "mqtt") return { ...base, text: line.text };
  const rest = line.text.replace(/^mqtt\s*/, "");
  const space = rest.indexOf(" ");
  const topic = space < 0 ? rest : rest.slice(0, space);
  const parts = topic.split("/");
  const direction = parts.length === 5 ? (parts[2] === "App" ? "to" : parts[2] === "device" ? "from" : undefined) : undefined;
  return direction ? { ...base, direction, text: space < 0 ? "" : rest.slice(space + 1) } : { ...base, text: rest };
}

/** [lines] with a new page's lines after them (none twice; a restarted server counts from 1 again), the newest [keep]. */
export function merge(lines: Shown[], page: LogLine[], keep = 3000): Shown[] {
  const seen = new Set(lines.map((l) => l.key));
  const added = page.map(describe).filter((l) => !seen.has(l.key));
  if (added.length === 0) return lines;
  const all = lines.concat(added);
  return all.length > keep ? all.slice(all.length - keep) : all;
}

/** The lines from the chosen sources whose text holds [search] (any case). */
export function filter(lines: Shown[], sources: Set<Source>, search: string): Shown[] {
  const q = search.trim().toLowerCase();
  return lines.filter((l) => sources.has(l.source) && (!q || l.lower.includes(q)));
}
