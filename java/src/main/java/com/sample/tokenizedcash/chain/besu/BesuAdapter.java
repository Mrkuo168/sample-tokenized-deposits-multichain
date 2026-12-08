package com.sample.tokenizedcash.chain.besu;

import com.sample.tokenizedcash.chain.Balance;
import com.sample.tokenizedcash.chain.ChainAdapter;
import com.sample.tokenizedcash.chain.SubmitResult;
import com.sample.tokenizedcash.chain.TokenInfo;
import com.sample.tokenizedcash.domain.ChainKind;
import com.sample.tokenizedcash.domain.InstructionRecord;
import java.io.IOException;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.time.Duration;
import java.util.List;
import java.util.Optional;
import org.web3j.abi.FunctionEncoder;
import org.web3j.abi.FunctionReturnDecoder;
import org.web3j.abi.TypeReference;
import org.web3j.abi.datatypes.Address;
import org.web3j.abi.datatypes.Bool;
import org.web3j.abi.datatypes.DynamicBytes;
import org.web3j.abi.datatypes.DynamicStruct;
import org.web3j.abi.datatypes.Function;
import org.web3j.abi.datatypes.StaticStruct;
import org.web3j.abi.datatypes.Type;
import org.web3j.abi.datatypes.Utf8String;
import org.web3j.abi.datatypes.generated.Bytes32;
import org.web3j.abi.datatypes.generated.Uint256;
import org.web3j.abi.datatypes.generated.Uint64;
import org.web3j.abi.datatypes.generated.Uint8;
import org.web3j.crypto.Credentials;
import org.web3j.protocol.Web3j;
import org.web3j.protocol.core.DefaultBlockParameterName;
import org.web3j.protocol.core.methods.request.Transaction;
import org.web3j.protocol.core.methods.response.EthSendTransaction;
import org.web3j.protocol.core.methods.response.TransactionReceipt;
import org.web3j.tx.RawTransactionManager;
import org.web3j.tx.response.PollingTransactionReceiptProcessor;
import org.web3j.utils.Numeric;

/**
 * Hyperledger Besu via web3j (TS: lib/chains/besu.ts). The SettlementConsumer
 * contract verifies the CSI signature and KeyRegistry roles on-chain; the
 * relayer only pays for and submits the transaction (gas price 0 on the
 * private IBFT network).
 */
public class BesuAdapter implements ChainAdapter {
  private final Web3j web3;
  private final String settlementContract;
  private final String tokenAddress;
  private final Credentials relayer;
  private final long chainId;
  private final long gasLimit;
  private final Duration receiptTimeout;

  public BesuAdapter(Web3j web3, String settlementContract, String tokenAddress, Credentials relayer, long chainId,
      long gasLimit, Duration receiptTimeout) {
    this.web3 = web3;
    this.settlementContract = settlementContract;
    this.tokenAddress = tokenAddress;
    this.relayer = relayer;
    this.chainId = chainId;
    this.gasLimit = gasLimit;
    this.receiptTimeout = receiptTimeout;
  }

  @Override
  public ChainKind chain() {
    return ChainKind.BESU;
  }

  /** ABI call data for {@code settle(((CSI) instruction, bytes signature) report)}. */
  static String encodeSettle(InstructionRecord i) {
    StaticStruct csi = new StaticStruct(
        new Bytes32(Numeric.hexStringToByteArray(i.instructionId())),
        new Bytes32(Numeric.hexStringToByteArray(i.messageDigest())),
        new Address(i.asset()),
        new Uint256(i.amount()),
        new Address(i.fromParty()),
        new Address(i.toParty()),
        new Uint64(BigInteger.valueOf(i.valueTime())),
        new Uint64(BigInteger.valueOf(i.createdAt())),
        new Uint64(BigInteger.valueOf(i.expiry())),
        new Uint8(BigInteger.valueOf(i.intent())),
        new Uint256(BigInteger.valueOf(i.chainId())),
        new Bytes32(Numeric.hexStringToByteArray(i.nonce())));
    DynamicStruct report = new DynamicStruct(csi, new DynamicBytes(Numeric.hexStringToByteArray(i.signature())));
    return FunctionEncoder.encode(new Function("settle", List.of(report), List.of()));
  }

  @Override
  public SubmitResult submit(InstructionRecord instruction) {
    if (isExecuted(instruction.instructionId())) {
      String ref = Optional.ofNullable(instruction.txHash()).or(() -> Optional.ofNullable(instruction.chainRef()))
          .orElse("already-executed");
      return new SubmitResult(ref, true);
    }
    if (relayer == null) {
      throw new IllegalStateException("No relayer key configured (platform.signer.relayer-private-key)");
    }
    try {
      RawTransactionManager txm = new RawTransactionManager(web3, relayer, chainId);
      EthSendTransaction sent = txm.sendTransaction(BigInteger.ZERO, BigInteger.valueOf(gasLimit),
          settlementContract, encodeSettle(instruction), BigInteger.ZERO);
      if (sent.hasError()) {
        throw new IllegalStateException("Besu rejected settle(): " + sent.getError().getMessage());
      }
      long attempts = Math.max(1, receiptTimeout.toMillis() / 500);
      TransactionReceipt receipt = new PollingTransactionReceiptProcessor(web3, 500, (int) attempts)
          .waitForTransactionReceipt(sent.getTransactionHash());
      if (!receipt.isStatusOK()) {
        throw new IllegalStateException("settle() reverted in tx " + receipt.getTransactionHash()
            + (receipt.getRevertReason() != null ? ": " + receipt.getRevertReason() : ""));
      }
      return new SubmitResult(receipt.getTransactionHash(), false);
    } catch (IOException | org.web3j.protocol.exceptions.TransactionException e) {
      throw new IllegalStateException("Besu submission failed: " + e.getMessage(), e);
    }
  }

  @Override
  public boolean isExecuted(String instructionId) {
    Function f = new Function("executed", List.of(new Bytes32(Numeric.hexStringToByteArray(instructionId))),
        List.of(new TypeReference<Bool>() {}));
    List<Type> out = call(settlementContract, f);
    return !out.isEmpty() && ((Bool) out.get(0)).getValue();
  }

  @Override
  public TokenInfo tokenInfo() {
    String token = requireToken();
    String name = (String) call(token, fn("name", new TypeReference<Utf8String>() {})).get(0).getValue();
    String symbol = (String) call(token, fn("symbol", new TypeReference<Utf8String>() {})).get(0).getValue();
    int decimals = ((BigInteger) call(token, fn("decimals", new TypeReference<Uint8>() {})).get(0).getValue())
        .intValueExact();
    BigInteger supply = (BigInteger) call(token, fn("totalSupply", new TypeReference<Uint256>() {})).get(0).getValue();
    return new TokenInfo(chain(), name, symbol, decimals, formatUnits(supply, decimals), supply.toString());
  }

  @Override
  public Balance balanceOf(String holder) {
    String token = requireToken();
    Function f = new Function("balanceOf", List.of(new Address(holder)), List.of(new TypeReference<Uint256>() {}));
    BigInteger balance = (BigInteger) call(token, f).get(0).getValue();
    int decimals = ((BigInteger) call(token, fn("decimals", new TypeReference<Uint8>() {})).get(0).getValue())
        .intValueExact();
    return new Balance(chain(), holder, formatUnits(balance, decimals), balance.toString());
  }

  @Override
  public String height() {
    try {
      return web3.ethBlockNumber().send().getBlockNumber().toString();
    } catch (IOException e) {
      throw new IllegalStateException("Besu RPC failed: " + e.getMessage(), e);
    }
  }

  private static Function fn(String name, TypeReference<?> out) {
    return new Function(name, List.of(), List.of(out));
  }

  @SuppressWarnings({"rawtypes", "unchecked"})
  private List<Type> call(String to, Function f) {
    try {
      String data = FunctionEncoder.encode(f);
      String from = relayer != null ? relayer.getAddress() : null;
      String result = web3.ethCall(Transaction.createEthCallTransaction(from, to, data), DefaultBlockParameterName.LATEST)
          .send()
          .getValue();
      return FunctionReturnDecoder.decode(result, f.getOutputParameters());
    } catch (IOException e) {
      throw new IllegalStateException("Besu RPC failed: " + e.getMessage(), e);
    }
  }

  private String requireToken() {
    if (tokenAddress == null || tokenAddress.isBlank()) {
      throw new IllegalStateException("platform.besu.token-address is not set");
    }
    return tokenAddress;
  }

  private static String formatUnits(BigInteger raw, int decimals) {
    BigDecimal v = new BigDecimal(raw, decimals).stripTrailingZeros();
    String s = v.scale() <= 0 ? v.setScale(1).toPlainString() : v.toPlainString();
    return s;
  }
}
