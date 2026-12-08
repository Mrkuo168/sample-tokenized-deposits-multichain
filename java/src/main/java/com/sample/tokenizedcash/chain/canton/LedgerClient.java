package com.sample.tokenizedcash.chain.canton;

import java.net.URI;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Supplier;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.JsonNode;

/**
 * Minimal client for the Canton JSON Ledger API v2 (Canton 3.x), only the
 * endpoints the relayer, watcher and chain reader need
 * (TS: lib/chains/canton/ledgerClient.ts):
 *
 * <pre>
 *   POST /v2/commands/submit-and-wait-for-transaction
 *   POST /v2/state/active-contracts
 *   GET  /v2/state/ledger-end
 * </pre>
 */
public class LedgerClient {
  private final RestClient http;
  private final String baseUrl;
  private final String userId;
  private final Supplier<String> token;
  private final String synchronizerId;

  /**
   * @param http a RestClient whose base URL is the participant's JSON API
   * @param token bearer JWT supplier; null for an unauthenticated LocalNet
   */
  public LedgerClient(RestClient http, String baseUrl, String userId, Supplier<String> token, String synchronizerId) {
    this.http = http;
    this.baseUrl = baseUrl.replaceAll("/$", "");
    this.userId = userId;
    this.token = token;
    this.synchronizerId = synchronizerId;
  }

  /** A created contract as returned by the ledger (createArgument kept as JSON). */
  public record CreatedEvent(String contractId, String templateId, JsonNode createArgument) {}

  public record Transaction(String updateId, long offset) {}

  public Transaction submitAndWait(String commandId, List<String> actAs, List<String> readAs,
      List<Map<String, Object>> commands) {
    Map<String, Object> inner = new LinkedHashMap<>();
    inner.put("commands", commands);
    inner.put("commandId", commandId);
    inner.put("userId", userId);
    inner.put("actAs", actAs);
    inner.put("readAs", readAs == null ? List.of() : readAs);
    if (synchronizerId != null && !synchronizerId.isBlank()) {
      inner.put("synchronizerId", synchronizerId);
    }
    JsonNode res = request(HttpMethod.POST, "/v2/commands/submit-and-wait-for-transaction",
        Map.of("commands", inner));
    JsonNode tx = res.path("transaction");
    return new Transaction(tx.path("updateId").asString(""), tx.path("offset").asLong(0));
  }

  public long ledgerEnd() {
    return request(HttpMethod.GET, "/v2/state/ledger-end", null).path("offset").asLong(0);
  }

  /** Active contracts of one template visible to {@code party}, at the current ledger end. */
  public List<CreatedEvent> activeContracts(String party, String templateId) {
    long offset = ledgerEnd();
    if (offset == 0) {
      return List.of();
    }
    Map<String, Object> templateFilter = Map.of("TemplateFilter",
        Map.of("value", Map.of("templateId", templateId, "includeCreatedEventBlob", false)));
    Map<String, Object> body = Map.of(
        "eventFormat", Map.of(
            "filtersByParty", Map.of(party, Map.of("cumulative", List.of(Map.of("identifierFilter", templateFilter)))),
            "verbose", false),
        "activeAtOffset", offset);
    JsonNode rows = request(HttpMethod.POST, "/v2/state/active-contracts", body);
    List<CreatedEvent> out = new ArrayList<>();
    if (rows != null && rows.isArray()) {
      for (JsonNode row : rows) {
        JsonNode created = row.path("contractEntry").path("JsActiveContract").path("createdEvent");
        if (!created.isMissingNode() && !created.isNull()) {
          out.add(new CreatedEvent(created.path("contractId").asString(""), created.path("templateId").asString(""),
              created.path("createArgument")));
        }
      }
    }
    return out;
  }

  private JsonNode request(HttpMethod method, String path, Object body) {
    String bearer = token == null ? null : token.get();
    if (bearer != null && !bearer.isBlank() && !isSafeForToken(baseUrl)) {
      throw new IllegalStateException(
          "Refusing to send the Ledger API token over plain http to a non-local host; use https");
    }
    RestClient.RequestBodySpec spec = http.method(method).uri(baseUrl + path).contentType(MediaType.APPLICATION_JSON);
    if (bearer != null && !bearer.isBlank()) {
      spec.header(HttpHeaders.AUTHORIZATION, "Bearer " + bearer);
    }
    if (body != null) {
      spec.body(body);
    }
    return spec.exchange((req, res) -> {
      String text = new String(res.getBody().readAllBytes(), java.nio.charset.StandardCharsets.UTF_8);
      if (!res.getStatusCode().is2xxSuccessful()) {
        throw new LedgerApiException("Ledger API " + method + " " + path + " failed: " + res.getStatusCode().value()
            + " " + text.substring(0, Math.min(300, text.length())), res.getStatusCode().value(), text);
      }
      return text.isEmpty() ? tools.jackson.databind.node.MissingNode.getInstance() : JSON.readTree(text);
    });
  }

  private static final tools.jackson.databind.json.JsonMapper JSON = tools.jackson.databind.json.JsonMapper.builder()
      .build();

  /** A bearer token may go over https, or over http only to a loopback LocalNet. */
  public static boolean isSafeForToken(String baseUrl) {
    URI url = URI.create(baseUrl);
    if ("https".equalsIgnoreCase(url.getScheme())) {
      return true;
    }
    return "http".equalsIgnoreCase(url.getScheme())
        && Set.of("localhost", "127.0.0.1", "[::1]", "::1").contains(url.getHost());
  }
}
