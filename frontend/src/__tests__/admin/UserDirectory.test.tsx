import { describe, it, expect, vi, beforeEach, afterEach } from "vitest";
import { render, screen } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import api from "../../api/axiosConfig";
import { UserDirectory } from "../../admin/UserDirectory";
import { setUiVersion } from "../../utils/uiVersion";
import type { User } from "../../types/domain.ts";

vi.mock("../../api/axiosConfig", () => ({
  default: { get: vi.fn(), put: vi.fn(), delete: vi.fn(), post: vi.fn() },
}));
vi.mock("../../components/ui/charts", () => ({
  BarChart: ({ children }: { children?: React.ReactNode }) => (
    <div>{children}</div>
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
  }),
}));

const users: User[] = [
  {
    id: "u1",
    name: "Alice",
    token: "",
    createdAt: "2023-10-25",
    wallets: 3,
    transactions: 12,
    openBankingEnabled: false,
  },
];

const renderDirectory = () =>
  render(
    <UserDirectory
      users={users}
      onDeleteClick={vi.fn()}
      onToggleOpenBanking={vi.fn()}
    />,
  );

beforeEach(() => {
  vi.mocked(api.get).mockReset();
  vi.mocked(api.get).mockResolvedValue({
    data: {
      walletsOwned: 3,
      totalTransactions: 12,
      manualCount: 12,
      importedCount: 0,
      recurringCount: 0,
      bulkImportedCount: 0,
      firstAddedAt: null,
      lastAddedAt: null,
      activeDaysLast30: 0,
      avgPerWeek: 0,
      weekly: [],
    },
  });
});

afterEach(() => {
  setUiVersion("v1");
});

describe("UserDirectory activity popup", () => {
  it.each(["v1", "v2"] as const)(
    "opens the activity panel when the name is clicked (%s)",
    async (ui) => {
      setUiVersion(ui);
      renderDirectory();
      const user = userEvent.setup();

      // v2 renders the name in both the table and the phone list; either opens the same panel.
      await user.click(screen.getAllByRole("button", { name: "Alice" })[0]);

      expect(api.get).toHaveBeenCalledWith(
        "/admin/management/users/u1/activity",
      );
      expect(await screen.findByText("Never")).toBeInTheDocument();
    },
  );

  it("keeps the delete button working without opening the panel", async () => {
    setUiVersion("v1");
    const onDelete = vi.fn();
    render(
      <UserDirectory
        users={users}
        onDeleteClick={onDelete}
        onToggleOpenBanking={vi.fn()}
      />,
    );
    await userEvent.click(screen.getByTitle("Delete User"));

    expect(onDelete).toHaveBeenCalledWith(users[0]);
    expect(api.get).not.toHaveBeenCalled();
  });
});
