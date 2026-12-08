package com.sample.tokenizedcash.api;

import com.sample.tokenizedcash.audit.AuditTrail;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

/** GET /audit/verify: recomputes the audit hash chain (auditors). */
@RestController
public class AuditController {
  private final AuditTrail audit;

  public AuditController(AuditTrail audit) {
    this.audit = audit;
  }

  @GetMapping("/audit/verify")
  public AuditTrail.ChainCheck verify() {
    return audit.verifyChain();
  }
}
