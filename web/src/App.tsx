import { useEffect } from "react";
import { Navigate, Route, Routes } from "react-router";
import { useLanguage } from "./i18n";
import { DashboardPage } from "./pages/Dashboard/DashboardPage";
import { ModePage } from "./pages/Mode/ModePage";
import { SettingsPage } from "./pages/Settings/SettingsPage";
import { LogPage } from "./pages/Log/LogPage";
import { ServerPage } from "./pages/Server/ServerPage";
import { ServerSettingsPage } from "./pages/ServerSettings/ServerSettingsPage";
import { IntegrationsPage } from "./pages/Integrations/IntegrationsPage";
import { StatsPage } from "./pages/Stats/StatsPage";
import { SignIn } from "./pages/SignIn/SignIn";
import { ConnectionBanner } from "./shell/ConnectionBanner";
import { TopBar } from "./shell/TopBar";
import { startLive } from "./store/live";
import { checkSession, session as sessionStore } from "./store/session";
import { useStore } from "./store/store";
import { IconSprite } from "./ui/Icon";
import styles from "./App.module.css";

/** Signed in: the shell and the pages; otherwise sign-in (or, on the first visit, choosing the password). */
export function App() {
  const language = useLanguage();
  const session = useStore(sessionStore);

  useEffect(() => void checkSession(), []);
  const signedIn = session.phase === "in";
  useEffect(() => (signedIn ? startLive() : undefined), [signedIn]);
  // The server didn't answer the first question: keep asking.
  const unreachable = session.phase === "unreachable";
  useEffect(() => {
    if (!unreachable) return;
    const retry = setInterval(() => void checkSession(), 10_000);
    return () => clearInterval(retry);
  }, [unreachable]);

  return (
    <div key={language}>
      <IconSprite />
      {session.phase === "choosePassword" || session.phase === "signedOut" ? (
        <SignIn key={session.phase} choose={session.phase === "choosePassword"} />
      ) : (
        <>
          <TopBar />
          <main className={styles.main}>
            {unreachable && <ConnectionBanner />}
            {signedIn && (
              <Routes>
                <Route path="/" element={<DashboardPage />} />
                <Route path="/b/:id" element={<DashboardPage />} />
                <Route path="/mode" element={<ModePage />} />
                <Route path="/b/:id/mode" element={<ModePage />} />
                <Route path="/stats" element={<StatsPage />} />
                <Route path="/b/:id/stats" element={<StatsPage />} />
                <Route path="/settings" element={<SettingsPage />} />
                <Route path="/b/:id/settings" element={<SettingsPage />} />
                <Route path="/server" element={<ServerPage />} />
                <Route path="/server/log" element={<LogPage />} />
                <Route path="/server/integrations" element={<IntegrationsPage />} />
                <Route path="/server/settings" element={<ServerSettingsPage />} />
                <Route path="*" element={<Navigate to="/" replace />} />
              </Routes>
            )}
          </main>
        </>
      )}
    </div>
  );
}
