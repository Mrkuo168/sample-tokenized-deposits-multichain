package com.sample.tokenizedcash.api;

import com.sample.tokenizedcash.domain.Amounts;
import com.sample.tokenizedcash.domain.FxRate;
import com.sample.tokenizedcash.fx.FxService;
import com.sample.tokenizedcash.service.ApiException;
import java.math.BigInteger;
import java.security.Principal;
import java.util.LinkedHashMap;
import java.util.Map;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

/** GET/POST /fx/rate and POST /fx/convert. */
@RestController
public class FxController {
  private final FxService fx;

  public FxController(FxService fx) {
    this.fx = fx;
  }

  public record SetRate(Long rate, String setBy) {}

  public record Convert(Object cadAmount) {}

  @PostMapping("/fx/rate")
  public Map<String, Object> set(@RequestBody SetRate body, Principal principal) {
    if (body.rate() == null || body.rate() <= 0) {
      throw new ApiException(400, "rate must be a positive integer (e.g., 14045 = 14.045 CAD→MXN)");
    }
    // The audited actor is the authenticated user; setBy is kept as a free-text label.
    String setBy = body.setBy() == null || body.setBy().isBlank() ? "manual" : body.setBy();
    FxRate record = fx.put(body.rate(), setBy + (principal != null ? " (" + principal.getName() + ")" : ""));
    Map<String, Object> m = new LinkedHashMap<>();
    m.put("rate", record.rate());
    m.put("effectiveAt", record.effectiveAt());
    m.put("display", record.display());
    m.put("source", "manual");
    m.put("setBy", record.setBy());
    return m;
  }

  @GetMapping("/fx/rate")
  public Map<String, Object> get() {
    FxRate latest = resolve();
    Map<String, Object> m = new LinkedHashMap<>();
    m.put("rate", latest.rate());
    m.put("display", latest.display());
    m.put("effectiveAt", latest.effectiveAt());
    m.put("source", latest.setBy());
    m.put("setBy", latest.setBy());
    return m;
  }

  @PostMapping("/fx/convert")
  public Map<String, Object> convert(@RequestBody Convert body) {
    BigInteger cad = Amounts.parsePositive(body.cadAmount());
    if (cad == null) {
      throw new ApiException(400, "cadAmount required (in smallest unit)");
    }
    FxRate latest = resolve();
    Map<String, Object> m = new LinkedHashMap<>();
    m.put("cadAmount", cad.toString());
    m.put("mxnAmount", FxService.convertCadToMxn(cad, latest.rate()).toString());
    m.put("rate", latest.rate());
    m.put("display", latest.display());
    m.put("source", latest.setBy());
    return m;
  }

  private FxRate resolve() {
    try {
      return fx.resolve();
    } catch (IllegalStateException e) {
      throw new ApiException(503, e.getMessage());
    }
  }
}
