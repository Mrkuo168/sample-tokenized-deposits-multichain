package com.sample.tokenizedcash.fx;

import com.sample.tokenizedcash.config.PlatformProperties;
import com.sample.tokenizedcash.config.TlsClients;
import java.time.Duration;
import com.sample.tokenizedcash.domain.FxRate;
import java.math.BigDecimal;
import java.math.RoundingMode;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.JsonNode;

/** Latest FXCADMXN observation from the Bank of Canada Valet API. */
@Component
public class BankOfCanadaRateSource implements FxRateSource {
  private final RestClient http;
  private final String url;

  public BankOfCanadaRateSource(RestClient.Builder builder, PlatformProperties props) {
    this.http = builder.clone().requestFactory(TlsClients.jdkRequestFactory(Duration.ofSeconds(10))).build();
    this.url = props.fx().bocUrl();
  }

  @Override
  public Quote latest() {
    JsonNode body = http.get().uri(url).retrieve().body(JsonNode.class);
    JsonNode obs = body == null ? null : body.path("observations").path(0);
    String value = obs == null ? "" : obs.path("FXCADMXN").path("v").asString("");
    if (value.isEmpty()) {
      throw new IllegalStateException("No rate in Bank of Canada response");
    }
    long rate = new BigDecimal(value).multiply(BigDecimal.valueOf(FxRate.FX_SCALE))
        .setScale(0, RoundingMode.HALF_UP).longValueExact();
    return new Quote(rate, obs.path("d").asString(""));
  }
}
