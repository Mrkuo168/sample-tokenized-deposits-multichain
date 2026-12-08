package com.sample.tokenizedcash.chain.sim;

import com.sample.tokenizedcash.chain.Balance;
import com.sample.tokenizedcash.chain.ChainAdapter;
import com.sample.tokenizedcash.chain.SubmitResult;
import com.sample.tokenizedcash.chain.TokenInfo;
import com.sample.tokenizedcash.chain.canton.CantonIdentity;
import com.sample.tokenizedcash.csi.CsiCodec;
import com.sample.tokenizedcash.domain.ChainKind;
import com.sample.tokenizedcash.domain.Constants;
import com.sample.tokenizedcash.domain.InstructionRecord;
import com.sample.tokenizedcash.domain.Intent;
import java.math.BigInteger;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;

/**
 * In-memory ledger for demos, local development and tests. Settles mints,
 * transfers and burns instantly, enforces balances and is idempotent on the
 * instructionId like the real ledgers. Holders are keyed by the native id
 * (Canton party) when present, else by the CSI address.
 */
public class SimulatedLedger implements ChainAdapter {
  private final ChainKind chain;
  private final String symbol;
  private final Map<String, String> executed = new ConcurrentHashMap<>();
  private final Map<String, BigInteger> balances = new ConcurrentHashMap<>();
  private final AtomicLong height = new AtomicLong();
  private BigInteger totalSupply = BigInteger.ZERO;

  public SimulatedLedger(ChainKind chain, String symbol) {
    this.chain = chain;
    this.symbol = symbol;
  }

  @Override
  public ChainKind chain() {
    return chain;
  }

  @Override
  public synchronized SubmitResult submit(InstructionRecord i) {
    String done = executed.get(i.instructionId());
    if (done != null) {
      return new SubmitResult(done, true);
    }
    String to = holder(i.cantonToParty(), i.toParty());
    String from = holder(i.cantonFromParty(), i.fromParty());
    BigInteger amount = i.amount();
    switch (i.intent()) {
      case Intent.MINT_ONLY -> {
        balances.merge(to, amount, BigInteger::add);
        totalSupply = totalSupply.add(amount);
      }
      case Intent.BURN_AND_MINT -> {
        debit(from, amount);
        balances.merge(to, amount, BigInteger::add);
      }
      case Intent.BURN_ONLY -> {
        debit(from, amount);
        totalSupply = totalSupply.subtract(amount);
      }
      default -> throw new IllegalArgumentException("Unsupported intent " + i.intent());
    }
    String ref = CsiCodec.keccakUtf8("sim:" + chain + ":" + i.instructionId());
    executed.put(i.instructionId(), ref);
    height.incrementAndGet();
    return new SubmitResult(ref, false);
  }

  private void debit(String holder, BigInteger amount) {
    BigInteger have = balances.getOrDefault(holder, BigInteger.ZERO);
    if (have.compareTo(amount) < 0) {
      throw new IllegalStateException("Insufficient balance for " + holder + ": have " + have + ", need " + amount);
    }
    balances.put(holder, have.subtract(amount));
  }

  @Override
  public boolean isExecuted(String instructionId) {
    return executed.containsKey(instructionId);
  }

  @Override
  public synchronized TokenInfo tokenInfo() {
    return new TokenInfo(chain, symbol + " (simulated " + chain + ")", symbol, Constants.TOKEN_DECIMALS,
        CantonIdentity.toDecimalString(totalSupply), totalSupply.toString());
  }

  @Override
  public Balance balanceOf(String holder) {
    BigInteger raw = balances.getOrDefault(key(holder), BigInteger.ZERO);
    return new Balance(chain, holder, CantonIdentity.toDecimalString(raw), raw.toString());
  }

  @Override
  public String height() {
    return Long.toString(height.get());
  }

  private static String holder(String nativeId, String address) {
    return key(nativeId != null && !nativeId.isBlank() ? nativeId : address);
  }

  private static String key(String id) {
    return id != null && id.startsWith("0x") ? id.toLowerCase(java.util.Locale.ROOT) : id;
  }
}
