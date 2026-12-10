// Whether the cells are in step, as the app's CellBalance: pure, so it can be tested.

export type Balance = "good" | "watch" | "off";

/** Limits for the gap between the highest and the lowest cell (mV). */
export interface Limits {
  watch: number;
  off: number;
  /** Near full, near empty or under heavy current: small charge differences show as bigger voltage gaps. */
  edge: boolean;
}

export function limits(soc: number | undefined, currentA: number | undefined): Limits {
  const edge = soc === undefined || soc >= 95 || soc <= 10 || Math.abs(currentA ?? 0) >= 10;
  return edge ? { watch: 200, off: 350, edge } : { watch: 100, off: 200, edge };
}

export function pack(spreadMv: number, l: Limits): Balance {
  if (spreadMv >= l.off) return "off";
  if (spreadMv >= l.watch) return "watch";
  return "good";
}

/** One cell by its distance from the average: half the pack limits, since a gap has two sides. */
export function cell(deviationMv: number, l: Limits): Balance {
  if (Math.abs(deviationMv) >= l.off / 2) return "off";
  if (Math.abs(deviationMv) >= l.watch / 2) return "watch";
  return "good";
}

/** The pack's state, as the app: green balanced, amber drifting, red out of balance. */
export const BALANCE_COLOR: Record<Balance, string> = { good: "var(--green)", watch: "var(--amber)", off: "var(--red)" };
/** A cell's bar: violet when fine (the app's), amber and red as the pack. */
export const BAR_COLOR: Record<Balance, string> = { good: "var(--violet)", watch: "var(--amber)", off: "var(--red)" };

/** The cells' figures: highest and lowest (value and number), average and spread. */
export function summary(cellsMv: number[]) {
  const max = Math.max(...cellsMv);
  const min = Math.min(...cellsMv);
  return {
    max, min,
    maxAt: cellsMv.indexOf(max) + 1,
    minAt: cellsMv.indexOf(min) + 1,
    average: cellsMv.reduce((a, b) => a + b, 0) / cellsMv.length,
    spread: max - min,
  };
}
