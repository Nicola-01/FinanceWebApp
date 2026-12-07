import { describe, it, expect } from "vitest";
import {
  bankNameOf,
  ruleMatches,
  suggestMatchText,
  suggestRuleName,
} from "../../../dashboard/settings/bankRuleMatch";
import type { BankRuleDirection, Transaction } from "../../../types/domain";

const rule = (
  matchText: string,
  regex = false,
  ignoreCase = true,
  direction: BankRuleDirection = "BOTH",
) => ({
  matchText,
  regex,
  ignoreCase,
  direction,
});

describe("ruleMatches", () => {
  it("never matches a blank text", () => {
    expect(ruleMatches(rule("  "), "ANYTHING", "EXPENSE")).toBe(false);
    expect(ruleMatches(rule(""), "", "EXPENSE")).toBe(false);
  });

  it("matches plain text as a case-insensitive contains by default", () => {
    expect(ruleMatches(rule("amzn"), "AMZN Mktp IT", "EXPENSE")).toBe(true);
    expect(ruleMatches(rule("netflix"), "Spotify", "EXPENSE")).toBe(false);
  });

  it("matches case-sensitively when ignoreCase is off", () => {
    expect(ruleMatches(rule("amzn", false, false), "AMZN", "EXPENSE")).toBe(
      false,
    );
    expect(ruleMatches(rule("AMZN", false, false), "AMZN", "EXPENSE")).toBe(
      true,
    );
  });

  it("trims the saved text before matching", () => {
    expect(ruleMatches(rule("  AMZN "), "AMZN Mktp", "EXPENSE")).toBe(true);
  });

  it("treats a regex as a find, not a full match", () => {
    expect(ruleMatches(rule("^AMZ", true), "AMZN Mktp", "EXPENSE")).toBe(true);
    expect(
      ruleMatches(rule("MKTP$", true, false), "AMZN Mktp", "EXPENSE"),
    ).toBe(false);
    expect(ruleMatches(rule("mktp$", true), "AMZN Mktp", "EXPENSE")).toBe(true);
  });

  it("honours ignoreCase for regexes", () => {
    expect(
      ruleMatches(rule("amzn\\s", true, true), "AMZN MKTP", "EXPENSE"),
    ).toBe(true);
    expect(
      ruleMatches(rule("amzn\\s", true, false), "AMZN MKTP", "EXPENSE"),
    ).toBe(false);
  });

  it("returns false for an invalid regex instead of throwing", () => {
    expect(ruleMatches(rule("(", true), "(", "EXPENSE")).toBe(false);
  });
});

describe("bankNameOf", () => {
  const tx = (name: string, notes?: string) => ({ name, notes }) as Transaction;

  it("uses the transaction name when there is no bank note", () => {
    expect(bankNameOf(tx("Coffee", undefined))).toBe("Coffee");
    expect(bankNameOf(tx("Coffee", "Recurring: Food (#2)"))).toBe("Coffee");
  });

  it("reads the bank name from a 'Bank: X' note", () => {
    expect(bankNameOf(tx("Renamed", "Bank: UNIPOLMOVE"))).toBe("UNIPOLMOVE");
  });

  it("stops at the first '; ' of a 'Bank: X; other note' note", () => {
    expect(
      bankNameOf(tx("Renamed", "Bank: UNIPOLMOVE; Recurring: Car (#3)")),
    ).toBe("UNIPOLMOVE");
  });
});

describe("suggestMatchText", () => {
  it("picks the longest letters-only word", () => {
    expect(suggestMatchText("AMZN Mktp IT Unipol")).toBe("Unipol");
  });

  it("skips words with digits or punctuation", () => {
    expect(suggestMatchText("PAYPAL*SPOTIFY 123")).toBe("SPOTIFY");
  });

  it("keeps the first of equally long words", () => {
    expect(suggestMatchText("ALPHA BRAVO")).toBe("ALPHA");
  });

  it("uses Unicode letters", () => {
    expect(suggestMatchText("CAFÉ-ÉLÉGANT 9")).toBe("ÉLÉGANT");
  });

  it("falls back to the trimmed full name when no word has 3 letters", () => {
    expect(suggestMatchText("  A1 B2  ")).toBe("A1 B2");
  });
});

describe("suggestRuleName", () => {
  it("title-cases the suggested token", () => {
    expect(suggestRuleName("UNIPOLMOVE")).toBe("Unipolmove");
  });

  it("title-cases each word of the fallback name", () => {
    expect(suggestRuleName("a1 b2")).toBe("A1 B2");
  });
});

describe("ruleMatches direction", () => {
  it("an INCOME rule skips an expense movement", () => {
    const r = rule("Ricarica", false, true, "INCOME");
    expect(ruleMatches(r, "Ricarica Revolut", "EXPENSE")).toBe(false);
    expect(ruleMatches(r, "Ricarica Revolut", "INCOME")).toBe(true);
  });

  it("an EXPENSE rule skips an income movement", () => {
    const r = rule("Revolut", false, true, "EXPENSE");
    expect(ruleMatches(r, "Revolut transfer", "INCOME")).toBe(false);
    expect(ruleMatches(r, "Revolut transfer", "EXPENSE")).toBe(true);
  });

  it("a BOTH rule matches either movement", () => {
    const r = rule("Revolut", false, true, "BOTH");
    expect(ruleMatches(r, "Revolut", "INCOME")).toBe(true);
    expect(ruleMatches(r, "Revolut", "EXPENSE")).toBe(true);
  });

  it("a missing direction behaves as BOTH", () => {
    const r = { matchText: "Revolut", regex: false, ignoreCase: true };
    expect(ruleMatches(r, "Revolut", "INCOME")).toBe(true);
    expect(ruleMatches(r, "Revolut", "EXPENSE")).toBe(true);
  });
});
