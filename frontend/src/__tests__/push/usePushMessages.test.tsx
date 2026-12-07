import { describe, it, expect, vi, beforeEach } from "vitest";
import { render, waitFor, act, screen } from "@testing-library/react";
import { MemoryRouter, useLocation } from "react-router-dom";

/** Current router location, read from the DOM. */
const currentLocation = () => screen.getByTestId("loc").textContent;

vi.mock("../../api/axiosConfig", () => ({
  default: { post: vi.fn().mockResolvedValue({}) },
}));
vi.mock("../../components/ui/ToastNotification", () => ({
  triggerToast: vi.fn(),
}));

import api from "../../api/axiosConfig";
import { triggerToast } from "../../components/ui/ToastNotification";
import { usePushMessages } from "../../push/usePushMessages";

const mockedPost = api.post as unknown as ReturnType<typeof vi.fn>;
const mockedToast = triggerToast as unknown as ReturnType<typeof vi.fn>;

const Bridge: React.FC = () => {
  usePushMessages();
  const loc = useLocation();
  return <output data-testid="loc">{`${loc.pathname}${loc.search}`}</output>;
};

let swTarget: EventTarget;

const renderAt = (url: string) =>
  render(
    <MemoryRouter initialEntries={[url]}>
      <Bridge />
    </MemoryRouter>,
  );

beforeEach(() => {
  mockedPost.mockClear();
  mockedToast.mockClear();
  swTarget = new EventTarget();
  Object.defineProperty(navigator, "serviceWorker", {
    configurable: true,
    value: swTarget,
  });
});

describe("usePushMessages", () => {
  it("acks the ?notif= param on mount and strips it from the url", async () => {
    renderAt("/dashboard/w1?tab=transactions&notif=abc123");

    await waitFor(() =>
      expect(mockedPost).toHaveBeenCalledWith("/notifications/abc123/ack"),
    );
    await waitFor(() =>
      expect(currentLocation()).toBe("/dashboard/w1?tab=transactions"),
    );
  });

  it("acks a notif that arrives by navigation (OPEN_NOTIFICATION)", async () => {
    renderAt("/settings");
    await act(async () => {
      swTarget.dispatchEvent(
        new MessageEvent("message", {
          data: {
            type: "OPEN_NOTIFICATION",
            url: "/dashboard/w1?tab=transactions&tx=t1&notif=n2",
          },
        }),
      );
    });

    await waitFor(() =>
      expect(mockedPost).toHaveBeenCalledWith("/notifications/n2/ack"),
    );
    expect(mockedPost).toHaveBeenCalledTimes(1);
    await waitFor(() =>
      expect(currentLocation()).toBe("/dashboard/w1?tab=transactions&tx=t1"),
    );
  });

  it("does not ack when there is no notif param", () => {
    renderAt("/dashboard/w1?tab=transactions");
    expect(mockedPost).not.toHaveBeenCalled();
  });

  it("toasts on a PUSH_RECEIVED service-worker message", () => {
    renderAt("/dashboard");

    swTarget.dispatchEvent(
      new MessageEvent("message", {
        data: {
          type: "PUSH_RECEIVED",
          payload: {
            title: "New transaction by @nicola",
            body: "Food · 12.50 EUR · Casa",
            url: "/dashboard/w1?tab=transactions",
            notificationId: "n1",
          },
        },
      }),
    );

    expect(mockedToast).toHaveBeenCalledWith(
      "New transaction by @nicola — Food · 12.50 EUR · Casa",
      true,
    );
  });

  it("navigates on an OPEN_NOTIFICATION service-worker message", async () => {
    renderAt("/settings");
    await act(async () => {
      swTarget.dispatchEvent(
        new MessageEvent("message", {
          data: { type: "OPEN_NOTIFICATION", url: "/dashboard/w1?tab=budget" },
        }),
      );
    });

    await waitFor(() =>
      expect(currentLocation()).toBe("/dashboard/w1?tab=budget"),
    );
  });
});
