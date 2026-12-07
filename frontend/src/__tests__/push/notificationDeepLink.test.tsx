import { describe, it, expect, vi, beforeEach, afterEach } from "vitest";
import { render, waitFor, act, screen } from "@testing-library/react";
import {
  MemoryRouter,
  Route,
  Routes,
  useLocation,
  useParams,
} from "react-router-dom";
import type { Wallet } from "../../types/domain";

vi.mock("../../api/axiosConfig", () => ({
  default: { post: vi.fn().mockResolvedValue({}) },
}));
vi.mock("../../components/ui/ToastNotification", () => ({
  triggerToast: vi.fn(),
}));

import api from "../../api/axiosConfig";
import { usePushMessages } from "../../push/usePushMessages";
import { useWalletRouting } from "../../dashboard/useWalletRouting";
import { walletSlug } from "../../utils/walletSlug";

const mockedPost = api.post as unknown as ReturnType<typeof vi.fn>;

// Wallet ids are full UUIDs, as the backend builds notification urls with them.
const wallets = [
  { id: "1111aaaa-0000-0000-0000-00000000aaaa", name: "Home" },
  { id: "2222bbbb-0000-0000-0000-00000000bbbb", name: "Trip" },
] as Wallet[];

/** Mirrors UserDashboard's wallet resolution (the canonical-slug redirect). */
const Dashboard: React.FC = () => {
  const { walletId } = useParams<{ walletId: string }>();
  useWalletRouting(wallets, false, walletId);
  const loc = useLocation();
  return <output data-testid="loc">{`${loc.pathname}${loc.search}`}</output>;
};

/** The push bridge, mounted beside the routes as App.tsx does. */
const Bridge: React.FC = () => {
  usePushMessages();
  return null;
};

/** Current router location, read from the DOM. */
const currentLocation = () => screen.getByTestId("loc").textContent;

let swTarget: EventTarget;

const renderAt = (url: string) =>
  render(
    <MemoryRouter initialEntries={[url]}>
      <Bridge />
      <Routes>
        <Route path="/dashboard/:walletId?" element={<Dashboard />} />
      </Routes>
    </MemoryRouter>,
  );

beforeEach(() => {
  mockedPost.mockClear();
  swTarget = new EventTarget();
  Object.defineProperty(navigator, "serviceWorker", {
    configurable: true,
    value: swTarget,
  });
});

afterEach(() => {
  window.history.replaceState(null, "", "/");
});

describe("notification deep link (push click)", () => {
  it("keeps tab and tx when the UUID url is canonicalised to the slug", async () => {
    renderAt(`/dashboard/${wallets[0].id}?tab=transactions&tx=t1`);
    const slug = walletSlug(wallets[0]);
    await waitFor(() =>
      expect(currentLocation()).toBe(
        `/dashboard/${slug}?tab=transactions&tx=t1`,
      ),
    );
  });

  it("keeps tab and tx when the app is already open (OPEN_NOTIFICATION)", async () => {
    renderAt(`/dashboard/${walletSlug(wallets[0])}?tab=subscription`);
    await act(async () => {
      swTarget.dispatchEvent(
        new MessageEvent("message", {
          data: {
            type: "OPEN_NOTIFICATION",
            url: `/dashboard/${wallets[1].id}?tab=transactions&tx=t9&notif=n1`,
          },
        }),
      );
    });
    await waitFor(() =>
      expect(currentLocation()).toBe(
        `/dashboard/${walletSlug(wallets[1])}?tab=transactions&tx=t9`,
      ),
    );
    expect(mockedPost).toHaveBeenCalledWith("/notifications/n1/ack");
  });
});
