package com.sample.tokenizedcash.config;

import com.sample.tokenizedcash.domain.ChainKind;
import java.time.Duration;
import java.util.List;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * All platform settings under the {@code platform.*} prefix. Environment
 * variables map in the usual Spring way (PLATFORM_CANTON_ISSUER_PARTY, ...).
 */
@ConfigurationProperties(prefix = "platform")
public record PlatformProperties(
    @DefaultValue("BESU") ChainKind defaultChain,
    @DefaultValue Besu besu,
    @DefaultValue Canton canton,
    @DefaultValue Signer signer,
    @DefaultValue Workers workers,
    @DefaultValue Fx fx,
    @DefaultValue Security security) {

  /**
   * @param ledger  "simulated" (in-memory, for demos and tests) or "rpc" (web3j against a Besu node)
   * @param mxWallet MX destination wallet for the automatic CA->MX transfer
   */
  public record Besu(
      @DefaultValue("simulated") String ledger,
      String rpcUrl,
      @DefaultValue("70924") long chainId,
      @DefaultValue("0x00000000000000000000000000000000000000c0") String settlementContract,
      String tokenAddress,
      String mxWallet,
      @DefaultValue("2000000") long gasLimit,
      @DefaultValue("30s") Duration receiptTimeout) {}

  /**
   * @param ledger "disabled", "simulated" or "json-api" (Canton JSON Ledger API v2)
   * @param allowedSigners comma list of address:roleMask; empty = derive from the configured CA/MX signers
   */
  public record Canton(
      @DefaultValue("disabled") String ledger,
      String ledgerUrl,
      @DefaultValue("tokenized-cash-relayer") String userId,
      @DefaultValue("deposit-token") String packageName,
      String issuerParty,
      String caParty,
      String mxParty,
      @DefaultValue("tCAD") String symbol,
      String synchronizerId,
      String token,
      @DefaultValue("1667329652") long chainId,
      String allowedSigners,
      @DefaultValue("25s") Duration requestTimeout) {

    public boolean enabled() {
      return issuerParty != null && !issuerParty.isBlank() && !"disabled".equalsIgnoreCase(ledger);
    }
  }

  /**
   * CSI and relayer signing keys. "local" keys are hex private keys for
   * development only; production uses an HSM/KMS provider (see README).
   */
  public record Signer(
      @DefaultValue("local") String provider,
      String caPrivateKey,
      String mxPrivateKey,
      String relayerPrivateKey,
      @DefaultValue("false") boolean allowLocalKeys) {}

  /** Background relayer / watcher loops (they replace the DynamoDB-stream Lambdas). */
  public record Workers(
      @DefaultValue("true") boolean enabled,
      @DefaultValue("BESU,CANTON") List<ChainKind> chains,
      @DefaultValue("1s") Duration relayerInterval,
      @DefaultValue("2s") Duration watcherInterval,
      @DefaultValue("60s") Duration lease,
      @DefaultValue("15m") Duration confirmationTimeout,
      @DefaultValue("20") int batchSize) {}

  public record Fx(
      @DefaultValue("true") boolean fetchEnabled,
      @DefaultValue("https://www.bankofcanada.ca/valet/observations/FXCADMXN/json?recent=1") String bocUrl,
      @DefaultValue("1h") Duration cacheTtl) {}

  /**
   * @param mode "oauth2" (JWT resource server, production) or "demo" (HTTP Basic, local only)
   * @param rolesClaim JWT claim holding the platform roles
   */
  public record Security(
      @DefaultValue("oauth2") String mode,
      @DefaultValue("roles") String rolesClaim,
      @DefaultValue List<String> demoUsers,
      @DefaultValue List<String> corsAllowedOrigins) {}
}
