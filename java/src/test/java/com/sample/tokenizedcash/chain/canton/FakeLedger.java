package com.sample.tokenizedcash.chain.canton;

import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

/** In-process fake of the JSON Ledger API endpoints the adapter uses (same as the TS test's fakeLedger). */
final class FakeLedger implements AutoCloseable {
  static final JsonMapper JSON = JsonMapper.builder().build();

  record Contract(String contractId, String templateId, Map<String, Object> createArgument) {}

  final List<Contract> contracts = new ArrayList<>();
  final List<JsonNode> submissions = new ArrayList<>();
  final List<String> authHeaders = new ArrayList<>();
  private final HttpServer server;

  FakeLedger() throws IOException {
    server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
    server.createContext("/", exchange -> {
      String path = exchange.getRequestURI().getPath();
      authHeaders.add(exchange.getRequestHeaders().getFirst("Authorization"));
      byte[] in = exchange.getRequestBody().readAllBytes();
      JsonNode body = in.length == 0 ? null : JSON.readTree(in);
      String out;
      int status = 200;
      switch (path) {
        case "/v2/state/ledger-end" -> out = "{\"offset\":42}";
        case "/v2/state/active-contracts" -> {
          JsonNode filters = body.path("eventFormat").path("filtersByParty");
          String party = filters.propertyNames().iterator().next();
          String tid = filters.path(party).path("cumulative").path(0).path("identifierFilter")
              .path("TemplateFilter").path("value").path("templateId").asString();
          ArrayNode rows = JSON.createArrayNode();
          for (Contract c : contracts) {
            if (c.templateId().equals(tid)) {
              ObjectNode created = JSON.createObjectNode();
              created.put("contractId", c.contractId());
              created.put("templateId", c.templateId());
              created.set("createArgument", JSON.valueToTree(c.createArgument()));
              ObjectNode row = JSON.createObjectNode();
              row.putObject("contractEntry").putObject("JsActiveContract").set("createdEvent", created);
              rows.add(row);
            }
          }
          out = JSON.writeValueAsString(rows);
        }
        case "/v2/commands/submit-and-wait-for-transaction" -> {
          submissions.add(body.path("commands"));
          out = "{\"transaction\":{\"updateId\":\"upd-1\",\"offset\":43,\"events\":[]}}";
        }
        default -> {
          status = 404;
          out = "not found";
        }
      }
      byte[] bytes = out.getBytes(StandardCharsets.UTF_8);
      exchange.sendResponseHeaders(status, bytes.length);
      exchange.getResponseBody().write(bytes);
      exchange.close();
    });
    server.start();
  }

  String url() {
    return "http://127.0.0.1:" + server.getAddress().getPort();
  }

  LedgerClient client(String token) {
    return new LedgerClient(RestClient.builder().build(), url(), "relayer", token == null ? null : () -> token, null);
  }

  @Override
  public void close() {
    server.stop(0);
  }
}
