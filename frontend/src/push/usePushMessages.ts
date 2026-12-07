import { useEffect, useRef } from "react";
import { useLocation, useNavigate } from "react-router-dom";
import api from "../api/axiosConfig";
import { triggerToast } from "../components/ui/ToastNotification";
import type { PushPayload } from "./swPayload";

/**
 * App-side bridge for push, mounted once (inside Router context). It:
 * - acks (deletes) the notification a push click opened, read from `?notif=<id>`
 *   on every location change, then strips the param through the router so the
 *   router's location never goes stale;
 * - listens for the service worker's messages: a foreground `PUSH_RECEIVED`
 *   becomes an in-app toast, an `OPEN_NOTIFICATION` navigates to its url.
 */
export function usePushMessages(): void {
  const navigate = useNavigate();
  const { pathname, search, hash } = useLocation();
  const ackedRef = useRef<string | null>(null);

  // Fire-and-forget ack; errors are ignored. The ref keeps one notif from being acked twice
  // when the strip below races a redirect that briefly re-adds the param.
  useEffect(() => {
    const params = new URLSearchParams(search);
    const notif = params.get("notif");
    if (!notif) return;
    if (ackedRef.current !== notif) {
      ackedRef.current = notif;
      void api.post(`/notifications/${notif}/ack`).catch(() => {});
    }
    params.delete("notif");
    const query = params.toString();
    navigate(
      { pathname, search: query ? `?${query}` : "", hash },
      { replace: true },
    );
  }, [pathname, search, hash, navigate]);

  useEffect(() => {
    if (!("serviceWorker" in navigator)) return;
    const onMessage = (event: MessageEvent) => {
      const data = event.data as
        { type?: string; payload?: PushPayload; url?: string } | undefined;
      if (!data || typeof data !== "object") return;
      if (data.type === "PUSH_RECEIVED" && data.payload) {
        triggerToast(`${data.payload.title} — ${data.payload.body}`, true);
      } else if (data.type === "OPEN_NOTIFICATION" && data.url) {
        navigate(data.url);
      }
    };
    navigator.serviceWorker.addEventListener("message", onMessage);
    return () =>
      navigator.serviceWorker.removeEventListener("message", onMessage);
  }, [navigate]);
}
