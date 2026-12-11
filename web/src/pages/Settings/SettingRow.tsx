import { useEffect, useRef, useState } from "react";
import type { Setting, SettingValue } from "../../api/types";
import { percent } from "../../format";
import { t } from "../../i18n";
import { Button } from "../../ui/Button";
import { FailureText } from "../../ui/FailureText";
import { Icon } from "../../ui/Icon";
import { Segmented } from "../../ui/Segmented";
import { shown } from "../../ui/setting";
import { Slider } from "../../ui/Slider";
import { Spinner } from "../../ui/Spinner";
import { Switch } from "../../ui/Switch";
import { PRESENTATION, titleOf } from "./layout";
import { useSettingChange } from "./useSettings";
import styles from "./Settings.module.css";

/** What is open under a row: its editor or the question before turning it off. */
export type Opened = "edit" | "confirm" | null;

interface Props {
  deviceId: string;
  setting: Setting;
  canChange: boolean;
  /** One editor or question on the page at a time; the page keeps which. */
  opened: Opened;
  onOpen: (o: Opened) => void;
}

/**
 * One setting as the app shows it: icon, title, the app's explanation, and its value or switch. A
 * number or choice opens an editor under the row; turning off what the app guards asks first.
 * [canChange] false (the battery or the server away): no value ("—") and no control.
 */
export function SettingRow({ deviceId, setting, canChange, opened, onOpen }: Props) {
  const { send, pending, failure } = useSettingChange(deviceId, setting);
  const control = useRef<HTMLButtonElement>(null);
  const wasOpen = useRef(false);
  const info = PRESENTATION[setting.id];
  const value = setting.pending ?? setting.value;
  const title = titleOf(setting);

  // Closing the editor or the question puts the focus back on the control that opened it, when the
  // focus was in it (another row opening keeps its own focus).
  // A control locked while its change is sent takes the focus once it is free again.
  const focusLater = useRef(false);
  useEffect(() => {
    if (opened) wasOpen.current = true;
    else if (wasOpen.current) {
      wasOpen.current = false;
      if (document.activeElement === document.body || document.activeElement === null) focusLater.current = true;
    }
    if (focusLater.current && !control.current?.disabled) {
      focusLater.current = false;
      control.current?.focus();
    }
  }, [opened, pending]);

  const toggle = (on: boolean) => {
    if (!on && info?.confirmOff) return onOpen("confirm");
    void send(on);
  };

  let end;
  if (!canChange) end = <span className={styles.value}>—</span>;
  // Not known yet (the app's "…"); not reported and never set: "Not set".
  else if (value === undefined) end = <span className={styles.value}>{setting.readable ? "…" : t("settings.not_set")}</span>;
  else if (setting.kind === "toggle") end = <Switch ref={control} on={value === true} label={title} disabled={pending || opened !== null} onChange={toggle} />;
  else
    end = (
      <button ref={control} type="button" className={styles.valueButton} aria-expanded={opened === "edit"} disabled={pending && opened !== "edit"} onClick={() => onOpen(opened === "edit" ? null : "edit")}>
        {shown(setting, value)}
        <Icon name="chev" size={16} />
      </button>
    );

  return (
    <div className={styles.item}>
      <div className={styles.row}>
        <span className={styles.icon}>{info ? <Icon name={info.icon} /> : null}</span>
        <span className={styles.text}>
          <span className={styles.title}>{title}</span>
          {info?.description && <span className={styles.desc}>{t(info.description)}</span>}
          {!setting.readable && <span className={styles.desc}>{t("settings.not_reported")}</span>}
        </span>
        <span className={styles.end}>
          {/* While its own editor sends, the Save button carries the spinner. */}
          <span className={styles.slot}>{pending && opened !== "edit" && <Spinner size={16} label={title} />}</span>
          {end}
        </span>
      </div>
      {failure && <FailureText outcome={failure} failed="common.change_setting_failed" className={styles.rowNote} />}
      {opened === "confirm" && info?.confirmOff && (
        <div className={styles.panel} role="group" aria-label={t(info.confirmOff.title)} onKeyDown={(e) => e.key === "Escape" && onOpen(null)}>
          <b>{t(info.confirmOff.title)}</b>
          <p>{t(info.confirmOff.body)}</p>
          <div className={styles.actions}>
            <Button variant="danger" onClick={() => (onOpen(null), void send(false))}>{t("settings.confirm_turn_off")}</Button>
            <Button variant="quiet" autoFocus onClick={() => onOpen(null)}>{t("settings.cancel")}</Button>
          </div>
        </div>
      )}
      {opened === "edit" && canChange && value !== undefined && typeof value !== "boolean" && (
        <Editor setting={setting} start={value} onCancel={() => onOpen(null)} onSave={async (v) => (await send(v)) && onOpen(null)} />
      )}
    </div>
  );
}

/** A number (slider, or a field for a plain number such as the port) or a choice; nothing is sent until Save. */
function Editor({ setting, start, onSave, onCancel }: { setting: Setting; start: SettingValue; onSave: (v: SettingValue) => Promise<unknown>; onCancel: () => void }) {
  const [draft, setDraft] = useState(start);
  const [busy, setBusy] = useState(false);
  const min = setting.min ?? 0;
  const max = setting.max ?? 100;
  const number = typeof draft === "number" ? draft : Number(draft);
  const valid = setting.kind === "choice" || (draft !== "" && Number.isInteger(number) && number >= min && number <= max);
  const save = async () => {
    setBusy(true);
    await onSave(draft);
    setBusy(false);
  };

  return (
    <div className={styles.panel} onKeyDown={(e) => e.key === "Escape" && !busy && onCancel()}>
      {setting.kind === "choice" ? (
        <Segmented
          label={titleOf(setting)} value={String(draft)} onChange={(v) => setDraft(Number(v))}
          options={(setting.options ?? []).map((o) => ({ value: String(o), label: shown(setting, o) }))}
        />
      ) : setting.unit ? (
        <div className={styles.slider}>
          <output className={styles.big}>
            {setting.id === "DepthOfDischarge"
              ? `${percent(number)} ${t("settings.dod_usable")} · ${percent(100 - number)} ${t("settings.dod_reserve")}`
              : shown(setting, number)}
          </output>
          <Slider value={number} min={min} max={max} step={setting.step ?? 1} label={titleOf(setting)} onInput={setDraft} />
          {setting.id === "DepthOfDischarge" && <span className={styles.note}>{t("settings.dod_range", min, max)}</span>}
        </div>
      ) : (
        <input
          className={styles.field} type="number" inputMode="numeric" min={min} max={max} step={setting.step ?? 1} value={String(draft)} aria-label={titleOf(setting)} aria-invalid={!valid}
          autoFocus onChange={(e) => setDraft(e.target.value === "" ? "" : Number(e.target.value))}
        />
      )}
      <div className={styles.actions}>
        <Button disabled={!valid || draft === start} busy={busy ? titleOf(setting) : undefined} onClick={() => void save()}>{t("settings.save")}</Button>
        <Button variant="quiet" disabled={busy} onClick={onCancel}>{t("settings.cancel")}</Button>
      </div>
    </div>
  );
}
