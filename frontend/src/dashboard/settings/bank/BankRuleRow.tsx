import { FontAwesomeIcon } from "@fortawesome/react-fontawesome";
import { faArrowRight } from "@fortawesome/free-solid-svg-icons";
import { TagBadge } from "../../../components/ui/TagBadge.tsx";
import type { BankRule } from "../../../types/domain";

const MARK =
  "inline-grid h-5 min-w-5 place-items-center rounded-[6px] border border-app-border px-1 text-[11px] leading-none text-app-faint";

/**
 * One rule as a single line (two lines when the row is narrow). The whole row opens the editor;
 * `onOpen` undefined makes it read-only (viewers).
 */
export function BankRuleRow({
  rule,
  onOpen,
}: {
  rule: BankRule;
  onOpen?: (rule: BankRule) => void;
}) {
  const usedBy = rule.usedBy.join(", ");
  return (
    // @container on the button: the inner grid switches on the row's own width.
    <button
      type="button"
      disabled={!onOpen}
      onClick={() => onOpen?.(rule)}
      className="@container block w-full px-3 py-2.5 text-left transition-colors hover:bg-app-card disabled:cursor-default disabled:hover:bg-transparent"
    >
      {/* Narrow: name + meta on line 1, match chip / arrow / tag on line 2.
          Wide (@lg): the original single line, children auto-placed in DOM order. */}
      <span className="grid grid-cols-[minmax(0,1fr)_auto_auto] items-center gap-x-3 gap-y-1.5 @lg:grid-cols-[150px_minmax(0,1fr)_auto_auto_auto]">
        <span className="min-w-0 truncate text-sm font-semibold text-app-text col-start-1 row-start-1 @lg:col-auto @lg:row-auto">
          {rule.name}
        </span>
        <span className="min-w-0 max-w-full truncate justify-self-start rounded-[var(--r-sm)] bg-app-card px-2 py-0.5 text-[13px] text-app-text col-start-1 row-start-2 @lg:col-auto @lg:row-auto">
          {rule.matchText}
        </span>
        <span className="flex items-center gap-1.5 justify-self-end col-span-2 col-start-2 row-start-1 @lg:col-auto @lg:row-auto">
          {(rule.renameTo || rule.clearName) && (
            <span
              className={MARK}
              role="img"
              title="Renames"
              aria-label="Renames"
            >
              ✎
            </span>
          )}
          {rule.regex && (
            <span className={MARK} role="img" title="Regex" aria-label="Regex">
              .*
            </span>
          )}
          {rule.usedBy.length > 0 && (
            <span
              className={MARK}
              role="img"
              title={`Used by: ${usedBy}`}
              aria-label={`Used by: ${usedBy}`}
            >
              ↻
            </span>
          )}
          <span
            className="text-xs tabular-nums text-app-faint"
            title="Transactions handled by this rule"
          >
            {rule.transactionCount} tx
          </span>
        </span>
        <span className="shrink-0 text-app-faint col-start-2 row-start-2 @lg:col-auto @lg:row-auto">
          <FontAwesomeIcon icon={faArrowRight} />
        </span>
        <span className="shrink-0 justify-self-end col-start-3 row-start-2 @lg:col-auto @lg:row-auto">
          <TagBadge tag={rule.tag ?? undefined} showParent={false} />
        </span>
      </span>
    </button>
  );
}
