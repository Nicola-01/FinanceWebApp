import { describe, it, expect, vi } from "vitest";
import { render } from "@testing-library/react";
import type { WaterfallRow } from "../../../dashboard/statistics/statsChartRows.ts";
import { YearWaterfallChart } from "../../../dashboard/statistics/YearWaterfallChart.tsx";

// Palette needs ThemeProvider; the colours are irrelevant to the selector check.
vi.mock("../../../dashboard/statistics/useChartPalette.ts", () => ({
  useChartPalette: () => ({
    income: "#income",
    expense: "#expense",
    neutral: "#neutral",
  }),
}));

// Real kit (no mock): checks the injected selector against the DOM the kit actually renders.
describe("YearWaterfallChart invested bar (real kit)", () => {
  const rows: WaterfallRow[] = [
    { label: "Start", value: 1000, total: true },
    { label: "Jan", value: 250 },
    { label: "Feb", value: -80 },
    { label: "Invested", value: -120 },
    { label: "Now", total: true },
  ];

  it("matches exactly one bar rect per bars group for the Invested step", () => {
    const { container } = render(
      <YearWaterfallChart rows={rows} byYear={false} currencySymbol="€" />,
    );
    const scope = container.querySelector("[data-invest-scope]")!;
    const css = container.querySelector("style")!.textContent!;
    // Pull the selector out of the injected rule so the test uses exactly what ships.
    const selector = css.slice(0, css.indexOf("{"));
    const matches = Array.from(container.querySelectorAll(selector));
    // Main bar + hover copy of the Invested step, and nothing else.
    expect(matches).toHaveLength(2);
    expect(
      matches.every((el) => el.closest("[data-invest-scope]") === scope),
    ).toBe(true);
    expect(matches.map((el) => el.getAttribute("data-ts-key")).sort()).toEqual([
      expect.stringMatching(/^wf-bars-hover:.*:i3$/),
      expect.stringMatching(/^wf-bars:.*:i3$/),
    ]);
  });
});
