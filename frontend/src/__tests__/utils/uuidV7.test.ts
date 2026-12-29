import { afterEach, describe, expect, it, vi } from "vitest";
import { uuidV7 } from "../../utils/uuidV7";

afterEach(() => vi.useRealTimers());

describe("uuidV7", () => {
  it("is a valid v7 UUID that sorts by creation time", () => {
    vi.useFakeTimers();
    vi.setSystemTime(1_000);
    const older = uuidV7();
    vi.setSystemTime(Date.UTC(2026, 11, 29));
    const newer = uuidV7();

    for (const id of [older, newer])
      expect(id).toMatch(
        /^[0-9a-f]{8}-[0-9a-f]{4}-7[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$/,
      );
    expect(newer > older).toBe(true);
  });
});
