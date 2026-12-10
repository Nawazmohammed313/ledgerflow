package com.ledgerflow.ledger;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.List;

/** SHA-256 hash chain over canonical entry bytes. Tampering breaks the chain. */
public final class HashChain {
  public static final String GENESIS_HASH = "GENESIS";

  private HashChain() {}

  public static String hash(String previousHash, String reference, List<LedgerLine> lines) {
    StringBuilder canonical = new StringBuilder(previousHash).append('|').append(reference);
    for (LedgerLine line : lines) {
      canonical
          .append('|')
          .append(line.getAccount())
          .append(':')
          .append(line.getDebitCents())
          .append(':')
          .append(line.getCreditCents());
    }
    try {
      byte[] digest =
          MessageDigest.getInstance("SHA-256")
              .digest(canonical.toString().getBytes(StandardCharsets.UTF_8));
      return HexFormat.of().formatHex(digest);
    } catch (NoSuchAlgorithmException e) {
      throw new IllegalStateException("SHA-256 unavailable", e);
    }
  }
}
