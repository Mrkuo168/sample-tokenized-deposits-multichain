package com.sample.tokenizedcash.service;

import java.util.Map;

/** A business error with an HTTP status and a JSON body (same bodies as the TS Lambdas). */
public class ApiException extends RuntimeException {
  private final int status;
  private final Map<String, Object> body;

  public ApiException(int status, String error) {
    this(status, Map.of("error", error));
  }

  public ApiException(int status, Map<String, Object> body) {
    super(String.valueOf(body.get("error")));
    this.status = status;
    this.body = body;
  }

  public int status() {
    return status;
  }

  public Map<String, Object> body() {
    return body;
  }
}
