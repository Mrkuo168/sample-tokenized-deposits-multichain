jest.mock("../../lib/kmsSigner", () => ({ KmsSigner: jest.fn() }));
jest.mock("../../lib/dynamo", () => ({}));
// eslint-disable-next-line @typescript-eslint/no-var-requires
const { parseAmount } = require("./handler");

describe("intake parseAmount", () => {
  it("accepts positive integers in smallest units", () => {
    expect(parseAmount("100000000000000000000")).toBe(100000000000000000000n);
    expect(parseAmount(5)).toBe(5n);
  });

  it("rejects malformed, zero, negative and fractional amounts", () => {
    for (const bad of ["", "abc", "0", "-1", "1.5", "1e18", null, undefined, {}]) {
      expect(parseAmount(bad)).toBeNull();
    }
  });
});
