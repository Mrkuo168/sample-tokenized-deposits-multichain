import { isSafeForToken, LedgerClient } from "./ledgerClient";

describe("Ledger API token transport", () => {
  it("allows https anywhere and http only on loopback", () => {
    expect(isSafeForToken("https://participant.bank.internal:7575")).toBe(true);
    expect(isSafeForToken("http://localhost:7575")).toBe(true);
    expect(isSafeForToken("http://127.0.0.1:7575")).toBe(true);
    expect(isSafeForToken("http://participant.bank.internal:7575")).toBe(false);
  });

  it("never sends the bearer token over plain http to a remote host", async () => {
    const fetchImpl = jest.fn();
    const client = new LedgerClient({
      baseUrl: "http://participant.bank.internal:7575",
      userId: "relayer",
      token: async () => "secret-jwt",
      fetchImpl: fetchImpl as unknown as typeof fetch,
    });
    await expect(client.ledgerEnd()).rejects.toThrow(/plain http/);
    expect(fetchImpl).not.toHaveBeenCalled();
  });
});
