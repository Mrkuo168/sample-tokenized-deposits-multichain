package com.sample.tokenizedcash.api;

import com.sample.tokenizedcash.chain.Balance;
import com.sample.tokenizedcash.chain.ChainAdapter;
import com.sample.tokenizedcash.chain.ChainAdapters;
import com.sample.tokenizedcash.chain.TokenInfo;
import com.sample.tokenizedcash.domain.ChainKind;
import com.sample.tokenizedcash.service.ApiException;
import java.util.Map;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** GET /chain/{token,balance,executed,block}?chain=besu|canton (defaults to Besu). */
@RestController
public class ChainController {
  private final ChainAdapters adapters;

  public ChainController(ChainAdapters adapters) {
    this.adapters = adapters;
  }

  @GetMapping("/chain/token")
  public TokenInfo token(@RequestParam(required = false) String chain) {
    return adapter(chain).tokenInfo();
  }

  @GetMapping("/chain/balance")
  public Map<String, Object> balance(@RequestParam(required = false) String chain,
      @RequestParam(required = false) String address) {
    if (address == null || address.isBlank()) {
      throw new ApiException(400, "address query param required");
    }
    ChainAdapter a = adapter(chain);
    Balance b = a.balanceOf(address);
    return Map.of("chain", a.chain(), "address", b.holder(), "balance", b.balance(), "balanceRaw", b.balanceRaw());
  }

  @GetMapping("/chain/executed")
  public Map<String, Object> executed(@RequestParam(required = false) String chain,
      @RequestParam(required = false) String instructionId) {
    if (instructionId == null || !instructionId.matches("0x[0-9a-fA-F]{64}")) {
      throw new ApiException(400, "instructionId query param required");
    }
    ChainAdapter a = adapter(chain);
    return Map.of("chain", a.chain(), "instructionId", instructionId, "executed", a.isExecuted(instructionId));
  }

  @GetMapping("/chain/block")
  public Map<String, Object> block(@RequestParam(required = false) String chain) {
    ChainAdapter a = adapter(chain);
    return Map.of("chain", a.chain(), "blockNumber", Long.parseLong(a.height()));
  }

  private ChainAdapter adapter(String chain) {
    try {
      return adapters.get(ChainKind.parse(chain, ChainKind.BESU));
    } catch (IllegalArgumentException e) {
      throw new ApiException(400, e.getMessage());
    }
  }
}
