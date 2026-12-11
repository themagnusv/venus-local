// The history tabs' range buttons, as the app's (History.kt): how long each one shows.

export type Window = "day" | "week" | "month";

/** Rolling windows ending now, with the point counts the app asks for. */
export const WINDOWS: Record<Window, { hours: number; points: number; tickHours: number }> = {
  day: { hours: 24, points: 288, tickHours: 6 },
  week: { hours: 24 * 7, points: 336, tickHours: 24 },
  month: { hours: 24 * 30, points: 360, tickHours: 24 * 7 },
};
