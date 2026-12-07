import React, { useEffect, useMemo, useState } from "react";
import api from "../api/axiosConfig";
import { ResponsiveOverlay } from "../components/ui/ResponsiveOverlay";
import { StatTile } from "../components/ui/StatTile";
import { SplitBar } from "../components/ui/SplitBar";
import { EmptyState } from "../components/ui/EmptyState";
import { Skeleton } from "../components/ui/Skeleton";
import {
  Bar,
  BarChart,
  BarXAxis,
  BarYAxis,
  ChartTooltip,
  Grid,
} from "../components/ui/charts";
import { useChartPalette } from "../dashboard/statistics/useChartPalette";
import { relativeAge } from "./backups/backupFormat";
import type { User, UserActivity } from "../types/domain.ts";

interface UserActivityPanelProps {
  /** The user to show; null keeps the panel closed. */
  user: User | null;
  onClose: () => void;
}

/** Loads the activity of `id`; the result is tagged with its id so a stale response never shows for another user. */
function useUserActivity(id: string | null) {
  const [result, setResult] = useState<{
    id: string;
    data?: UserActivity;
    failed?: boolean;
  } | null>(null);

  useEffect(() => {
    if (!id) return;
    let active = true;
    api
      .get<UserActivity>(`/admin/management/users/${id}/activity`)
      .then((res) => active && setResult({ id, data: res.data }))
      .catch(() => active && setResult({ id, failed: true }));
    return () => {
      active = false;
    };
  }, [id]);

  if (!id || result?.id !== id)
    return { loading: !!id, data: undefined, failed: false };
  return { loading: false, data: result.data, failed: !!result.failed };
}

// Week starts are dates (or ISO instants); format in UTC so the day never shifts.
const weekLabel = (weekStart: string) =>
  new Date(weekStart).toLocaleDateString("en-GB", {
    day: "numeric",
    month: "short",
    timeZone: "UTC",
  });

/**
 * Body of the popup. Mounted only while the overlay is open (ResponsiveOverlay renders its
 * children inside an open-guard), so the fetch and the theme-bound palette run on demand.
 */
const ActivityContent: React.FC<{ userId: string }> = ({ userId }) => {
  const { loading, data, failed } = useUserActivity(userId);
  const palette = useChartPalette();

  const weekRows = useMemo(
    () =>
      (data?.weekly ?? []).map((w) => ({
        label: weekLabel(w.weekStart),
        count: w.count,
      })),
    [data],
  );

  // Hidden segments (count 0) drop out of both the bar and the legend.
  const sources = data
    ? [
        {
          id: "manual",
          label: "Manual",
          value: data.manualCount,
          color: "var(--brand-1)",
        },
        {
          id: "csv",
          label: "CSV import",
          value: data.bulkImportedCount,
          color: palette.kept,
        },
        {
          id: "bank",
          label: "Bank",
          value: data.importedCount,
          color: palette.warn,
        },
        {
          id: "recurring",
          label: "Recurring",
          value: data.recurringCount,
          color: palette.neutral,
        },
      ].filter((s) => s.value > 0)
    : [];

  return (
    <div className="flex flex-col gap-6 p-5 sm:p-6">
      {loading ? (
        <>
          <div className="grid grid-cols-2 gap-3 sm:grid-cols-4">
            {[0, 1, 2, 3].map((i) => (
              <Skeleton key={i} className="h-[88px] rounded-[16px]" />
            ))}
          </div>
          <Skeleton className="h-40 rounded-[16px]" />
        </>
      ) : failed ? (
        <p className="text-[14px] text-app-danger">
          Couldn't load this user's activity.
        </p>
      ) : data && data.totalTransactions === 0 ? (
        <EmptyState
          title="No transactions yet"
          description="This user hasn't added any transactions."
        />
      ) : data ? (
        <>
          <div className="grid grid-cols-2 gap-3">
            <StatTile
              label="Last added"
              value={
                data.lastAddedAt ? (
                  <span
                    title={new Date(data.lastAddedAt).toLocaleString("en-GB")}
                  >
                    {relativeAge(data.lastAddedAt, null)}
                  </span>
                ) : (
                  "Never"
                )
              }
            />
            <StatTile
              label="Per week"
              value={data.avgPerWeek.toFixed(1)}
              sub="last 12 weeks"
            />
            <StatTile
              label="Active days"
              value={String(data.activeDaysLast30)}
              sub="of the last 30"
            />
            <StatTile
              label="Transactions"
              value={String(data.totalTransactions)}
              sub={
                <>
                  in <strong>{data.walletsOwned}</strong>{" "}
                  {data.walletsOwned === 1 ? "wallet" : "wallets"} owned
                </>
              }
            />
          </div>

          <section>
            <h4 className="m-0 mb-2 text-[13px] font-semibold text-app-muted">
              Added per week
            </h4>
            <BarChart
              data={weekRows}
              xDataKey="label"
              aspectRatio="3 / 1"
              margin={{ top: 12, right: 8, bottom: 24, left: 28 }}
              ariaLabel="Transactions added per week, last 12 weeks"
            >
              <Grid horizontal />
              <Bar dataKey="count" label="Added" fill="var(--brand-1)" />
              <BarXAxis />
              <BarYAxis numTicks={3} />
              <ChartTooltip />
            </BarChart>
            <p className="m-0 mt-2 text-[13px] text-app-faint">
              Typed in by hand only: CSV imports, bank sync and recurring runs
              are left out.
            </p>
          </section>

          <section className="grid gap-3">
            <h4 className="m-0 text-[13px] font-semibold text-app-muted">
              How they're added
            </h4>
            <SplitBar
              ariaLabel={`Transactions added manually ${data.manualCount}, from CSV import ${data.bulkImportedCount}, from bank sync ${data.importedCount}, from subscriptions ${data.recurringCount}`}
              segments={sources}
              legend={false}
            />
            <ul className="flex flex-wrap gap-x-[18px] gap-y-1.5 text-[13px] text-app-muted">
              {sources.map((s) => (
                <li key={s.id} className="flex items-center">
                  <span
                    aria-hidden="true"
                    className="mr-1.5 inline-block h-[9px] w-[9px] rounded-[3px]"
                    style={{ backgroundColor: s.color }}
                  />
                  {s.label}
                  <b className="ml-1 font-semibold text-app-text">{s.value}</b>
                </li>
              ))}
            </ul>
          </section>
        </>
      ) : null}
    </div>
  );
};

/** Admin popup with one user's app usage: counts and timing only, never amounts. */
export const UserActivityPanel: React.FC<UserActivityPanelProps> = ({
  user,
  onClose,
}) => (
  <ResponsiveOverlay
    open={!!user}
    onClose={onClose}
    title={user?.name ?? ""}
    subtitle={
      user?.createdAt
        ? `Joined ${new Date(user.createdAt).toLocaleDateString("en-GB", { day: "numeric", month: "short", year: "numeric" })}`
        : undefined
    }
    width={520}
  >
    {user && <ActivityContent userId={user.id} />}
  </ResponsiveOverlay>
);

export default UserActivityPanel;
