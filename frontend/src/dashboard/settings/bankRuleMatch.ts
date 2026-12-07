import type { BankRuleDirection, Transaction } from "../../types/domain";

const BANK_NOTE = "Bank: ";

/** Mirrors BankMatchRule.appliesTo: money-in/out rules skip the other movements. */
export function directionAllows(
  direction: BankRuleDirection | undefined,
  type: Transaction["type"],
): boolean {
  return !direction || direction === "BOTH" || direction === type;
}

/**
 * Mirrors the backend BankMatchRule: the saved text is trimmed, a regex is a `find`,
 * and the rule's direction must allow the movement's type.
 */
export function ruleMatches(
  rule: {
    matchText: string;
    regex: boolean;
    ignoreCase: boolean;
    direction?: BankRuleDirection;
  },
  bankName: string,
  type: Transaction["type"],
): boolean {
  if (!directionAllows(rule.direction, type)) return false;
  const text = rule.matchText.trim();
  if (!text) return false;
  if (!rule.regex) {
    return rule.ignoreCase
      ? bankName.toLowerCase().includes(text.toLowerCase())
      : bankName.includes(text);
  }
  try {
    return new RegExp(text, rule.ignoreCase ? "i" : "").test(bankName);
  } catch {
    return false;
  }
}

/** The bank's own name: a renamed import keeps it in its "Bank: <name>" note. */
export function bankNameOf(tx: Transaction): string {
  const notes = tx.notes ?? "";
  if (!notes.startsWith(BANK_NOTE)) return tx.name;
  const rest = notes.slice(BANK_NOTE.length);
  const end = rest.indexOf("; ");
  return end < 0 ? rest : rest.slice(0, end);
}

/** The longest letters-only word (3+ chars) of the bank name, else the whole trimmed name. */
export function suggestMatchText(bankName: string): string {
  let best = "";
  for (const word of bankName.split(/[^\p{L}]+/u)) {
    if (word.length >= 3 && word.length > best.length) best = word;
  }
  return best || bankName.trim();
}

/** The suggested match text in Title Case, e.g. "UNIPOLMOVE" -> "Unipolmove". */
export function suggestRuleName(bankName: string): string {
  return suggestMatchText(bankName)
    .toLowerCase()
    .replace(
      /(^|[^\p{L}])(\p{L})/gu,
      (_, sep: string, ch: string) => sep + ch.toUpperCase(),
    );
}
