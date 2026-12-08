package com.sample.tokenizedcash.chain.canton;

/** Non-2xx answer from the Canton JSON Ledger API. */
public class LedgerApiException extends RuntimeException {
  private final int status;
  private final String body;

  public LedgerApiException(String message, int status, String body) {
    super(message);
    this.status = status;
    this.body = body;
  }

  public int status() {
    return status;
  }

  /** The ledger rejected the command id as a duplicate (already submitted). */
  public boolean isDuplicate() {
    return status == 409 || (body != null && (body.contains("DUPLICATE_COMMAND") || body.contains("ALREADY_EXISTS")));
  }
}
