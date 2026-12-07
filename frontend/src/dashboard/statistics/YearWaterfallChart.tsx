import {
  BarChartLoading,
  BarXAxis,
  BarYAxis,
  ChartTooltip,
  Grid,
  Waterfall,
  WaterfallChart,
} from "@/components/ui/charts";
import { useId } from "react";
import { KitNoData } from "./KitChartShared.tsx";
import { StatCard } from "./StatCard.tsx";
import { compactAmount } from "./kitChartData.ts";
import type { WaterfallRow } from "./statsChartRows.ts";
import { useChartPalette } from "./useChartPalette.ts";

interface YearWaterfallChartProps {
  rows: WaterfallRow[];
  /** True for the all-time view (one step per year), false for the year view (one step per month). */
  byYear: boolean;
  currencySymbol: string;
  /** Rows are still loading: draw the bar placeholder at the chart's size. */
  loading?: boolean;
  /** Render without the card shell + heading (the parent group card provides them). */
  bare?: boolean;
}

/** v2: waterfall of the balance from the start of the period through each period's spending (investments split out) to now. */
export function YearWaterfallChart({
  rows,
  byYear,
  currencySymbol,
  loading = false,
  bare = false,
}: YearWaterfallChartProps) {
  const { income, expense, neutral } = useChartPalette();
  const scope = useId();
  // The kit has no per-bar fill: recolour the Invested step (main bar + hover copy) to the invest violet.
  const investedIndex = rows.findIndex((r) => r.label === "Invested");
  const title = byYear ? "How the years added up" : "How the year added up";
  const sub = byYear
    ? "Each year's income minus spending, what you invested, and where you are now."
    : "Start of the year, each month's income minus spending, what you invested, where you are now.";
  const fmt = (v: number) =>
    (v < 0 ? "−" : "") +
    Math.round(Math.abs(v)).toLocaleString("it-IT") +
    " " +
    currencySymbol;

  return (
    <StatCard title={title} subtitle={sub} bare={bare}>
      {loading ? (
        <BarChartLoading
          aspectRatio="3 / 1"
          margin={{ top: 24, right: 12, bottom: 28, left: 44 }}
        />
      ) : rows.length === 0 || rows.every((r) => !r.value) ? (
        <KitNoData />
      ) : (
        <div data-invest-scope={scope}>
          {investedIndex >= 0 && (
            <style>{`[data-invest-scope="${scope}"] rect[data-ts-key^="wf-bars"][data-ts-key$=":i${investedIndex}"]{fill:var(--color-app-invest)}`}</style>
          )}
          <WaterfallChart
            data={rows}
            xDataKey="label"
            aspectRatio="3 / 1"
            margin={{ top: 24, right: 12, bottom: 28, left: 44 }}
            ariaLabel="Balance at the start, each period's income minus spending, what you invested, and now"
          >
            <Grid horizontal />
            <Waterfall
              dataKey="value"
              totalKey="total"
              positiveFill={income}
              negativeFill={expense}
              totalFill={neutral}
              showConnectors
              showValues
              formatValue={fmt}
              radius={4}
            />
            <BarXAxis showAllLabels />
            <BarYAxis numTicks={4} formatValue={compactAmount} />
            <ChartTooltip />
          </WaterfallChart>
        </div>
      )}
    </StatCard>
  );
}
