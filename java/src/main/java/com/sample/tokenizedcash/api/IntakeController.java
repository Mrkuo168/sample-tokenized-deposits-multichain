package com.sample.tokenizedcash.api;

import com.sample.tokenizedcash.service.IntakeService;
import java.util.Map;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;

/** POST /mint and POST /redeem (same contract as the TypeScript intake Lambda). */
@RestController
public class IntakeController {
  private final IntakeService intake;

  public IntakeController(IntakeService intake) {
    this.intake = intake;
  }

  @PostMapping("/mint")
  public ResponseEntity<Map<String, Object>> mint(@RequestBody IntakeService.MintRequest body,
      @RequestHeader(name = "Idempotency-Key", required = false) String idempotencyKey) {
    IntakeService.Result r = intake.mint(body, idempotencyKey);
    return ResponseEntity.status(r.status()).body(r.body());
  }

  @PostMapping("/redeem")
  public ResponseEntity<Map<String, Object>> redeem(@RequestBody IntakeService.RedeemRequest body,
      @RequestHeader(name = "Idempotency-Key", required = false) String idempotencyKey) {
    IntakeService.Result r = intake.redeem(body, idempotencyKey);
    return ResponseEntity.status(r.status()).body(r.body());
  }
}
