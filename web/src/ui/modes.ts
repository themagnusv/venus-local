import type { WorkMode } from "../api/types";
import type { Key } from "../i18n";
import type { IconName } from "./Icon";

/** Each mode's name, the app's description of it and its icon. */
export const MODE: Record<WorkMode, { name: Key; description: Key | null; icon: IconName }> = {
  Ups: { name: "common.mode_ups", description: "mode.mode_ups_desc", icon: "shield" },
  Manual: { name: "common.mode_manual", description: "mode.mode_manual_desc", icon: "mode" },
  SelfConsumption: { name: "common.mode_self_consumption", description: "mode.mode_self_consumption_desc", icon: "grid" },
  AiOptimization: { name: "common.mode_ai", description: "mode.mode_ai_desc", icon: "gauge" },
  Passive: { name: "common.mode_passive", description: null, icon: "sliders" },
};
