import { useEffect, useState } from "react";
import { Link } from "react-router";
import type { Device, Setting } from "../../api/types";
import { t, type Key } from "../../i18n";
import { BatteryPage, pagePath } from "../../shell/BatteryPage";
import { live, loadSettings } from "../../store/live";
import { useStore } from "../../store/store";
import { liveStatus } from "../../ui/activity";
import { Button } from "../../ui/Button";
import { Card } from "../../ui/Card";
import { FailureText } from "../../ui/FailureText";
import { Icon } from "../../ui/Icon";
import { MODE } from "../../ui/modes";
import { BatteryCard } from "./BatteryCard";
import { layout } from "./layout";
import { SettingRow, type Opened } from "./SettingRow";
import { useClockSync } from "./useSettings";
import styles from "./Settings.module.css";

/** `/settings` for the first battery, `/b/{id}/settings` for a chosen one: the app's Settings screen. */
export function SettingsPage() {
  return (
    <BatteryPage page="/settings" skeleton={<Skeleton />}>
      {(device, stale) => <Settings device={device} stale={stale} />}
    </BatteryPage>
  );
}

function Settings({ device, stale }: { device: Device; stale: boolean }) {
  const { revision, settings } = useStore(live);
  const list = settings[device.id];
  // Settings are the battery's live values: shown and changed only while it answers and the server is there.
  const canChange = liveStatus(device) !== null && !stale;
  // One editor or question at a time, as one primary button per view.
  const [open, setOpen] = useState<{ id: string; what: Exclude<Opened, null> } | null>(null);

  useEffect(() => void loadSettings(device.id), [device.id, revision]);
  // An editor open when the battery stops answering closes; it doesn't come back by itself.
  useEffect(() => {
    if (!canChange) setOpen(null);
  }, [canChange]);

  const cards = list ? layout(list) : null;
  const rows = (items: Setting[]) =>
    items.map((s) => (
      <SettingRow
        key={s.id} deviceId={device.id} setting={s} canChange={canChange}
        opened={open?.id === s.id ? open.what : null} onOpen={(what) => setOpen(what ? { id: s.id, what } : null)}
      />
    ));
  const card = (title: Key | null, items: Setting[], note?: Key) =>
    items.length > 0 && (
      <Card title={title ? t(title) : undefined} label={title ? undefined : t("settings.settings_title")}>
        <div className={styles.rows}>{rows(items)}</div>
        {note && <p className={styles.cardNote}>{t(note)}</p>}
      </Card>
    );

  return (
    <div className={styles.page}>
      <div className={styles.main}>
        <Card label={t("settings.settings_title")}>
          <div className={styles.rows}>
            <ModeRow device={device} canChange={canChange} />
            {device.features.includes("clock") && <TimeRow deviceId={device.id} canChange={canChange} />}
            {cards ? rows(cards.main) : <div className={styles.placeholder} />}
          </div>
        </Card>
        {cards && card("settings.setting_grid_limit", cards.gridLimit, cards.gridLimit.some((s) => s.id !== "MaxChargePower") ? "settings.grid_limit_note" : undefined)}
        {cards && card("settings.group_advanced", cards.advanced)}
        {cards && card("settings.group_other", cards.other)}
      </div>
      <BatteryCard device={device} live={canChange} serverUp={!stale} />
    </div>
  );
}

/** Mode: the battery's mode now; opens the Mode page. */
function ModeRow({ device, canChange }: { device: Device; canChange: boolean }) {
  const mode = canChange ? liveStatus(device)?.mode : undefined;
  return (
    <Link to={pagePath("/mode", device.id)} className={`${styles.row} ${styles.linkRow}`}>
      <span className={styles.icon}><Icon name="sliders" /></span>
      <span className={styles.text}>
        <span className={styles.title}>{t("settings.setting_mode")}</span>
      </span>
      <span className={styles.end}>
        <span className={styles.value}>{mode ? t(MODE[mode].name) : "—"}</span>
        <Icon name="arrow" size={16} />
      </span>
    </Link>
  );
}

/** Time: the battery's clock set to the server's ("Sync now"); schedules run on it. */
function TimeRow({ deviceId, canChange }: { deviceId: string; canChange: boolean }) {
  const { sync, busy, failure } = useClockSync(deviceId);
  return (
    <div className={styles.item}>
      <div className={styles.row}>
        <span className={styles.icon}><Icon name="clock" /></span>
        <span className={styles.text}>
          <span className={styles.title}>{t("settings.setting_time")}</span>
          <span className={styles.desc}>{t("settings.details_clock_desc")}</span>
        </span>
        <span className={styles.end}>
          {canChange && (
            <Button variant="ghost" busy={busy ? t("common.change_clock_running") : undefined} onClick={() => void sync()}>
              {t("settings.setting_time_sync")}
            </Button>
          )}
        </span>
      </div>
      {failure && <FailureText outcome={failure} failed="common.change_failed" className={styles.rowNote} />}
    </div>
  );
}

function Skeleton() {
  return (
    <div className={styles.page} aria-busy="true">
      <div className={styles.main}>
        <div className={`${styles.placeholder} ${styles.tall}`} />
      </div>
      <div className={`${styles.placeholder} ${styles.tall}`} />
    </div>
  );
}
