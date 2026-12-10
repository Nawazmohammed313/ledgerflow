import { describe, expect, it } from "vitest";
import { formatCents } from "./types";

describe("formatCents", () => {
  it("formats 4999 cents as $49.99", () => {
    expect(formatCents(4999)).toBe("$49.99");
  });
  it("formats zero", () => {
    expect(formatCents(0)).toBe("$0.00");
  });
});
