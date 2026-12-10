import { useCallback, useEffect, useRef, useState } from "react";
import { api } from "../../api/http";
import type { Device, Rule, Schedule, Setting, WorkMode } from "../../api/types";
import { applyChange, type Failure } from "../../store/changes";
import { liveStatus } from "../../ui/activity";
import { freeSlot, newRule } from "./schedule";

/** How long a confirmed switch waits for the battery's status to show the new mode. */
const SHOW_WAIT_MS = 60_000;

/**
 * Switching the mode. Busy from Apply until the server's answer and then, once the battery took it,
 * until its status shows the new mode (a minute at most).
 */
export function useModeSwitch(device: Device) {
  const current = liveStatus(device)?.mode;
  const [switching, setSwitching] = useState<WorkMode | null>(null);
  const [taken, setTaken] = useState(false);
  const [failure, setFailure] = useState<{ mode: WorkMode; outcome: Failure } | null>(null);

  // A failure belongs to the moment: once the battery's mode moves on, it's no longer news.
  useEffect(() => setFailure(null), [current]);

  useEffect(() => {
    if (!switching || !taken) return;
    if (current === switching) return setSwitching(null);
    const giveUp = setTimeout(() => setSwitching(null), SHOW_WAIT_MS);
    return () => clearTimeout(giveUp);
  }, [switching, taken, current]);

  const apply = async (mode: WorkMode) => {
    setFailure(null);
    setTaken(false);
    setSwitching(mode);
    const outcome = await applyChange(device.id, "mode", () => api.setMode(device.id, mode));
    if (outcome === "ok") return setTaken(true);
    setSwitching(null);
    setFailure({ mode, outcome });
  };

  return { current, switching, failure, apply };
}

/**
 * UPS charging power: [draft] while the slider moves, sent on letting go. A value let go of while the
 * previous one is still on its way is sent right after it, so the slider never has to lock.
 */
export function useUpsPower(deviceId: string, setting: Setting) {
  const confirmed = typeof setting.value === "number" && setting.readable ? setting.value : null;
  const [draft, setDraft] = useState<number | null>(null);
  const [busy, setBusy] = useState(false);
  const [failure, setFailure] = useState<Failure | null>(null);
  const next = useRef<number | null>(null);

  const send = async (watts: number) => {
    setFailure(null);
    setBusy(true);
    const outcome = await applyChange(deviceId, `setting:${setting.id}`, () => api.setSetting(deviceId, setting.id, watts));
    const queued = next.current;
    next.current = null;
    if (queued !== null && queued !== watts) return send(queued);
    setBusy(false);
    // Taken: the battery's value is shown from here on; not taken: it shows again.
    setDraft(null);
    if (outcome !== "ok") setFailure(outcome);
  };

  const commit = (watts: number) => {
    if (busy) next.current = watts;
    else if (watts === confirmed) setDraft(null);
    else void send(watts);
  };

  const value = draft ?? (typeof setting.pending === "number" ? setting.pending : confirmed);
  // Sent from here, or from the app and still on its way.
  const pending = busy || setting.pending !== undefined;
  return { value, pending, failure, move: setDraft, commit };
}

/** What is open in the editor: a rule being changed or a new one, and how sending it goes. */
export interface Editing {
  rule: Rule;
  isNew: boolean;
  busy: "save" | "delete" | null;
  failure: Failure | null;
}

/**
 * Manual rules: the editor (one rule at a time, sent on Save or Delete) and the switches. The schedule
 * reloads after each change; if the open rule disappears underneath (deleted elsewhere) the editor
 * closes, and a new rule whose slot was taken elsewhere moves to the next free one.
 */
export function useRuleChanges(deviceId: string, schedule: Schedule | null, reload: () => void) {
  const [editing, setEditing] = useState<Editing | null>(null);
  const [toggling, setToggling] = useState<ReadonlySet<number>>(new Set());
  const [toggleFailure, setToggleFailure] = useState<{ slot: number; outcome: Failure } | null>(null);

  useEffect(() => {
    if (!schedule) return;
    setEditing((e) => {
      if (!e || e.busy) return e;
      const used = schedule.rules.some((r) => r.slot === e.rule.slot);
      if (!e.isNew) return used ? e : null;
      if (!used) return e;
      const slot = freeSlot(schedule.rules, schedule.maxRules);
      return slot === null ? null : { ...e, rule: { ...e.rule, slot } };
    });
  }, [schedule]);

  const open = useCallback((rule: Rule) => setEditing({ rule: { ...rule, days: [...rule.days] }, isNew: false, busy: null, failure: null }), []);
  const add = () => {
    const slot = schedule && freeSlot(schedule.rules, schedule.maxRules);
    if (schedule && slot != null) setEditing({ rule: newRule(slot, schedule), isNew: true, busy: null, failure: null });
  };
  const change = (rule: Rule) => setEditing((e) => e && { ...e, rule, failure: null });
  const cancel = () => setEditing((e) => (e?.busy ? e : null));

  const send = async (kind: "save" | "delete") => {
    if (!editing) return;
    const rule = editing.rule;
    setEditing({ ...editing, busy: kind, failure: null });
    const outcome = await applyChange(deviceId, `rule:${rule.slot}`, () => (kind === "save" ? api.saveRule(deviceId, rule) : api.deleteRule(deviceId, rule.slot)));
    if (outcome === "ok") {
      setEditing(null);
      // The change event reloads too; asking here keeps the rows right when the stream is slow.
      reload();
    } else {
      setEditing((e) => e && { ...e, busy: null, failure: outcome });
    }
  };

  const toggle = async (rule: Rule, enabled: boolean) => {
    setToggleFailure(null);
    setToggling((s) => new Set(s).add(rule.slot));
    const outcome = await applyChange(deviceId, `rule:${rule.slot}`, () => api.saveRule(deviceId, { ...rule, enabled }));
    setToggling((s) => {
      const left = new Set(s);
      left.delete(rule.slot);
      return left;
    });
    if (outcome === "ok") reload();
    else setToggleFailure({ slot: rule.slot, outcome });
  };

  return { editing, open, add, change, cancel, save: () => void send("save"), remove: () => void send("delete"), toggling, toggleFailure, toggle };
}
