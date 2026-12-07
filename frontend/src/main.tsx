import { StrictMode } from "react";
import { createRoot } from "react-dom/client";
import "./index.css";
import App from "./App.tsx";
import { BrowserRouter } from "react-router-dom";
import { applyUiVersion } from "./utils/uiVersion";
// @ts-expect-error virtual module from vite-plugin-pwa
import { registerSW } from "virtual:pwa-register";

// autoUpdate: a new service worker takes over and the page reloads by itself.
registerSW({ immediate: true });

// Global so the event is captured as early as possible (avoids a race with React).
window._pwaInstallPrompt = null;
window.addEventListener("beforeinstallprompt", (e) => {
  e.preventDefault();
  window._pwaInstallPrompt = e;
});

applyUiVersion();

createRoot(document.getElementById("root")!).render(
  <StrictMode>
    <BrowserRouter>
      <App />
    </BrowserRouter>
  </StrictMode>,
);
