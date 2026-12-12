import type { Setting } from "../../api/types";
import { t, type Key } from "../../i18n";
import type { IconName } from "../../ui/Icon";

/** How the app shows a well-known setting: its title and icon (app SettingPresentation). */
export interface Presentation {
  title: Key;
  icon: IconName;
  /** Turning it off asks first (the app's title and body). */
  confirmOff?: { title: Key; body: Key };
}

export const PRESENTATION: Record<string, Presentation> = {
  BackupPower: {
    title: "settings.setting_backup", icon: "socket",
    confirmOff: { title: "settings.confirm_backup_title", body: "settings.confirm_backup_body" },
  },
  Bluetooth: {
    title: "settings.setting_bluetooth", icon: "bluetooth",
    confirmOff: { title: "settings.confirm_bluetooth_title", body: "settings.confirm_bluetooth_body" },
  },
  LedLight: { title: "settings.setting_led", icon: "bulb" },
  DepthOfDischarge: { title: "settings.setting_dod", icon: "battery" },
  LocalApi: {
    title: "settings.setting_local_api", icon: "router",
    confirmOff: { title: "settings.confirm_local_api_title", body: "settings.confirm_local_api_body" },
  },
  LocalApiPort: { title: "settings.setting_local_api_port", icon: "plug" },
  MaxChargePower: { title: "settings.setting_max_charge", icon: "charge" },
  PowerClass: { title: "settings.setting_power_class", icon: "supply" },
  MaxDischargePower: { title: "settings.setting_max_discharge", icon: "supply" },
  GridTargetOffset: { title: "settings.setting_offset", icon: "sliders" },
  PeakShaving: { title: "settings.setting_peak", icon: "gauge" },
  PeakShavingLimit: { title: "settings.setting_peak_limit", icon: "gauge" },
  SurplusFeedIn: { title: "settings.setting_surplus", icon: "sun" },
};

/** The app's cards and their order (SettingsLayout); Mode and Time are rows of the first card. */
const MAIN = ["BackupPower", "Bluetooth", "LedLight", "DepthOfDischarge", "LocalApi", "LocalApiPort"];
const GRID_LIMIT = ["MaxChargePower", "PowerClass", "MaxDischargePower"];
const ADVANCED = ["GridTargetOffset", "PeakShaving", "PeakShavingLimit", "SurplusFeedIn"];
/** Shown elsewhere: UPS charging power is part of the Mode page. */
const ELSEWHERE = new Set(["UpsChargePower"]);

export interface Layout {
  main: Setting[];
  gridLimit: Setting[];
  advanced: Setting[];
  other: Setting[];
}

/** The battery's settings in the app's cards; a card with nothing in it isn't shown. */
export function layout(settings: Setting[]): Layout {
  const pick = (ids: string[]) => ids.flatMap((id) => settings.filter((s) => s.id === id));
  const peakOn = settings.find((s) => s.id === "PeakShaving")?.value === true;
  const placed = new Set([...MAIN, ...GRID_LIMIT, ...ADVANCED, ...ELSEWHERE]);
  return {
    main: pick(MAIN),
    gridLimit: pick(GRID_LIMIT),
    // As the app: the draw limit only matters while peak shaving is on.
    advanced: pick(ADVANCED).filter((s) => s.id !== "PeakShavingLimit" || peakOn),
    other: settings.filter((s) => !placed.has(s.id)),
  };
}

/** The setting's name: the app's for well-known ids, else the driver's title, else its id. */
export const titleOf = (s: Setting) => (PRESENTATION[s.id] ? t(PRESENTATION[s.id]!.title) : (s.title ?? s.id));
