package com.sample.tokenizedcash.chain;

import com.sample.tokenizedcash.chain.besu.BesuAdapter;
import com.sample.tokenizedcash.chain.canton.CantonAdapter;
import com.sample.tokenizedcash.chain.canton.LedgerClient;
import com.sample.tokenizedcash.chain.sim.SimulatedLedger;
import com.sample.tokenizedcash.config.PlatformProperties;
import com.sample.tokenizedcash.config.TlsClients;
import com.sample.tokenizedcash.domain.ChainKind;
import java.util.ArrayList;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.client.RestClient;
import org.web3j.crypto.Credentials;
import org.web3j.protocol.Web3j;
import org.web3j.protocol.http.HttpService;

/** Creates one adapter per enabled ledger from {@code platform.besu.ledger} / {@code platform.canton.ledger}. */
@Configuration
public class ChainAdapterConfig {
  private static final Logger log = LoggerFactory.getLogger(ChainAdapterConfig.class);

  @Bean
  ChainAdapters chainAdapters(PlatformProperties props, RestClient.Builder restClientBuilder) {
    return new ChainAdapters(build(props, restClientBuilder));
  }

  static List<ChainAdapter> build(PlatformProperties props, RestClient.Builder restClientBuilder) {
    List<ChainAdapter> list = new ArrayList<>();
    PlatformProperties.Besu besu = props.besu();
    switch (besu.ledger()) {
      case "simulated" -> {
        log.warn("Besu ledger is SIMULATED (in-memory)");
        list.add(new SimulatedLedger(ChainKind.BESU, "tCAD"));
      }
      case "rpc" -> {
        if (besu.rpcUrl() == null || besu.rpcUrl().isBlank()) {
          throw new IllegalStateException("platform.besu.rpc-url is required when platform.besu.ledger=rpc");
        }
        String key = props.signer().relayerPrivateKey();
        Credentials relayer = key == null || key.isBlank() ? null : Credentials.create(key);
        Web3j web3 = Web3j.build(new HttpService(besu.rpcUrl(), TlsClients.okHttp()));
        list.add(new BesuAdapter(web3, besu.settlementContract(), besu.tokenAddress(), relayer, besu.chainId(),
            besu.gasLimit(), besu.receiptTimeout()));
      }
      case "disabled" -> log.info("Besu ledger disabled");
      default -> throw new IllegalStateException("Unknown platform.besu.ledger: " + besu.ledger());
    }

    PlatformProperties.Canton canton = props.canton();
    if (canton.enabled()) {
      switch (canton.ledger()) {
        case "simulated" -> {
          log.warn("Canton ledger is SIMULATED (in-memory)");
          list.add(new SimulatedLedger(ChainKind.CANTON, canton.symbol()));
        }
        case "json-api" -> {
          if (canton.ledgerUrl() == null || canton.ledgerUrl().isBlank()) {
            throw new IllegalStateException("platform.canton.ledger-url is required for the json-api ledger");
          }
          RestClient http = restClientBuilder.clone()
              .requestFactory(TlsClients.jdkRequestFactory(canton.requestTimeout()))
              .build();
          String token = canton.token();
          LedgerClient ledger = new LedgerClient(http, canton.ledgerUrl(), canton.userId(),
              token == null || token.isBlank() ? null : () -> token, canton.synchronizerId());
          list.add(new CantonAdapter(ledger, canton.packageName(), canton.issuerParty(), canton.symbol()));
        }
        default -> throw new IllegalStateException("Unknown platform.canton.ledger: " + canton.ledger());
      }
    }
    return list;
  }
}
