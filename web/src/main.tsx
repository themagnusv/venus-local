import { StrictMode } from "react";
import { createRoot } from "react-dom/client";
import { BrowserRouter } from "react-router";
import { App } from "./App";
import { getLanguage } from "./i18n";
import "./styles/tokens.css";
import "./styles/base.css";

document.documentElement.lang = getLanguage();
// `?still`: no motion, for screenshots of the finished state.
if (new URLSearchParams(location.search).has("still")) document.documentElement.classList.add("still");

createRoot(document.getElementById("root")!).render(
  <StrictMode>
    <BrowserRouter>
      <App />
    </BrowserRouter>
  </StrictMode>,
);
