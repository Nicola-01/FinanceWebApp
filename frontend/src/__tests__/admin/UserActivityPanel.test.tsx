import { describe, it, expect, vi, beforeEach } from "vitest";
import React from "react";
import { render, screen, waitFor } from "@testing-library/react";
import api from "../../api/axiosConfig";
import { UserActivityPanel } from "../../admin/UserActivityPanel";
import type { User, UserActivity } from "../../types/domain.ts";

vi.mock("../../api/axiosConfig", () => ({
  default: { get: vi.fn(), put: vi.fn(), delete: vi.fn(), post: vi.fn() },
}));
// The chart kit draws SVG/canvas that jsdom can't lay out; the panel only needs it mounted.
vi.mock("../../components/ui/charts", () => ({
  BarChart: ({ children }: { children?: React.ReactNode }) => (
    <div data-testid="bar-chart">{children}</div>
  ),
  Bar: () => null,
  BarXAxis: () => null,
  BarYAxis: () => null,
  ChartTooltip: () => null,
  Grid: () => null,
}));
vi.mock("../../dashboard/statistics/useChartPalette.ts", () => ({
  useChartPalette: () => ({
    isV2: true,
    income: "#income",
    expense: "#expense",
    balance: "#balance",
    grid: "",
    axis: "",
    warn: "#warn",
    subscription: "#subscription",
    neutral: "#neutral",
    kept: "#kept",
  }),
}));

const user: User = {
  id: "u1",
  name: "Alice",
  token: "",
  createdAt: "2023-10-25",
  wallets: 2,
  transactions: 12,
};

const activity = (overrides: Partial<UserActivity> = {}): UserActivity => ({
  walletsOwned: 2,
  totalTransactions: 12,
  manualCount: 7,
  importedCount: 3,
  recurringCount: 2,
  bulkImportedCount: 4,
  firstAddedAt: "2024-01-01T10:00:00Z",
  lastAddedAt: new Date(Date.now() - 3 * 86_400_000).toISOString(),
  activeDaysLast30: 9,
  avgPerWeek: 2.5,
  weekly: Array.from({ length: 12 }, (_, i) => ({
    weekStart: `2026-11-${String(i + 1).padStart(2, "0")}`,
    count: i,
  })),
  ...overrides,
});

beforeEach(() => {
  vi.mocked(api.get).mockReset();
});

describe("UserActivityPanel", () => {
  it("renders the usage tiles from the response", async () => {
    vi.mocked(api.get).mockResolvedValue({ data: activity() });
    render(<UserActivityPanel user={user} onClose={vi.fn()} />);

    expect(await screen.findByText("3d ago")).toBeInTheDocument();
    expect(screen.getByText("2.5")).toBeInTheDocument();
    expect(screen.getByText("last 12 weeks")).toBeInTheDocument();
    expect(screen.getByText("9")).toBeInTheDocument();
    expect(screen.getByText("12")).toBeInTheDocument();
    const walletsCount = screen.getByText("2", { selector: "strong" });
    expect(walletsCount.parentElement?.textContent).toBe("in 2 wallets owned");
    expect(screen.getByText("Joined 25 Oct 2023")).toBeInTheDocument();
    expect(api.get).toHaveBeenCalledWith("/admin/management/users/u1/activity");
  });

  it("lists the CSV import source with its count", async () => {
    vi.mocked(api.get).mockResolvedValue({ data: activity() });
    render(<UserActivityPanel user={user} onClose={vi.fn()} />);

    expect(await screen.findByText("CSV import")).toBeInTheDocument();
    expect(screen.getByText("4")).toBeInTheDocument();
    expect(
      screen.getByRole("img", { name: /from CSV import 4/ }),
    ).toBeInTheDocument();
  });

  it("hides the CSV import segment and legend item when its count is 0", async () => {
    vi.mocked(api.get).mockResolvedValue({
      data: activity({ bulkImportedCount: 0 }),
    });
    render(<UserActivityPanel user={user} onClose={vi.fn()} />);

    await screen.findByText("Manual");
    expect(screen.queryByText("CSV import")).not.toBeInTheDocument();
    expect(screen.getByText("Bank")).toBeInTheDocument();
    expect(screen.getByText("Recurring")).toBeInTheDocument();
  });

  it("explains that the weekly chart counts manual entries only", async () => {
    vi.mocked(api.get).mockResolvedValue({ data: activity() });
    render(<UserActivityPanel user={user} onClose={vi.fn()} />);

    expect(
      await screen.findByText(
        "Typed in by hand only: CSV imports, bank sync and recurring runs are left out.",
      ),
    ).toBeInTheDocument();
  });

  it("shows Never when the user has no last-added date", async () => {
    vi.mocked(api.get).mockResolvedValue({
      data: activity({ lastAddedAt: null, firstAddedAt: null }),
    });
    render(<UserActivityPanel user={user} onClose={vi.fn()} />);

    expect(await screen.findByText("Never")).toBeInTheDocument();
  });

  it("shows the empty state when the user has no transactions", async () => {
    vi.mocked(api.get).mockResolvedValue({
      data: activity({ totalTransactions: 0, lastAddedAt: null }),
    });
    render(<UserActivityPanel user={user} onClose={vi.fn()} />);

    expect(await screen.findByText("No transactions yet")).toBeInTheDocument();
    expect(screen.queryByText("Per week")).not.toBeInTheDocument();
  });

  it("shows a short error message when the request fails", async () => {
    vi.mocked(api.get).mockRejectedValue(new Error("boom"));
    render(<UserActivityPanel user={user} onClose={vi.fn()} />);

    expect(
      await screen.findByText("Couldn't load this user's activity."),
    ).toBeInTheDocument();
  });

  it("never shows a currency symbol", async () => {
    vi.mocked(api.get).mockResolvedValue({ data: activity() });
    render(<UserActivityPanel user={user} onClose={vi.fn()} />);

    await screen.findByText("3d ago");
    await waitFor(() => expect(document.body.textContent).not.toContain("€"));
  });
});
