import { describe, expect, it, vi } from "vitest";
import { fireEvent, render, screen } from "@testing-library/react";
import { ComingUpColumn } from "../../../dashboard/transaction/ComingUpColumn";
import type { ComingUpItem } from "../../../dashboard/transaction/comingUp";
import type { Subscription } from "../../../types/domain";

const item = (
  id: string,
  patch: Partial<Subscription>,
  days: number,
  label: string,
): ComingUpItem => ({
  sub: {
    id,
    name: `Sub ${id}`,
    amount: 12.99,
    type: "EXPENSE",
    status: "ACTIVE",
    tag: { name: "Film", icon: "film", colorHex: "#ff5a5a" },
    ...patch,
  } as Subscription,
  days,
  label,
  soon: days <= 3,
});

describe("ComingUpColumn", () => {
  it("shows the empty line when nothing is due", () => {
    render(<ComingUpColumn items={[]} currency="EUR" onSelect={vi.fn()} />);
    expect(
      screen.getByText("Nothing due in the next 31 days"),
    ).toBeInTheDocument();
  });

  it("renders name, signed amount and relative due label", () => {
    render(
      <ComingUpColumn
        items={[
          item("a", {}, 2, "in 2 days"),
          item("b", { type: "INCOME", amount: 1750 }, 15, "in 15 days"),
        ]}
        currency="EUR"
        onSelect={vi.fn()}
      />,
    );
    expect(screen.getByText("Coming up")).toBeInTheDocument();
    expect(screen.getByText("Sub a")).toBeInTheDocument();
    expect(screen.getByText("−12,99 €")).toBeInTheDocument();
    expect(screen.getByText(/^\+1\D?750,00 €$/)).toBeInTheDocument();
    expect(screen.getByText("in 2 days")).toHaveClass("text-app-warn");
    expect(screen.getByText("in 15 days")).toHaveClass("text-app-muted");
  });

  it("shows Reminder instead of an amount for amount-pending subscriptions", () => {
    render(
      <ComingUpColumn
        items={[item("r", { amount: 0, amountPending: true }, 5, "in 5 days")]}
        currency="EUR"
        onSelect={vi.fn()}
      />,
    );
    const reminder = screen.getByText("Reminder");
    expect(reminder).toHaveClass("text-app-muted");
    expect(reminder).not.toHaveClass("text-app-income");
    expect(screen.queryByText(/0,00/)).not.toBeInTheDocument();
  });

  it("opens the subscription on click and Enter", () => {
    const onSelect = vi.fn();
    const a = item("a", {}, 2, "in 2 days");
    render(<ComingUpColumn items={[a]} currency="EUR" onSelect={onSelect} />);
    const row = screen.getByRole("button", { name: /Sub a/ });
    fireEvent.click(row);
    fireEvent.keyDown(row, { key: "Enter" });
    expect(onSelect).toHaveBeenCalledTimes(2);
    expect(onSelect).toHaveBeenCalledWith(a.sub);
  });
});
