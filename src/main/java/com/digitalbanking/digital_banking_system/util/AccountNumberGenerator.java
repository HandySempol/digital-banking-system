package com.digitalbanking.digital_banking_system.util;

import com.digitalbanking.digital_banking_system.sharding.ShardResolver;
import org.springframework.stereotype.Component;

import java.security.SecureRandom;
import java.util.OptionalInt;

@Component
public class AccountNumberGenerator {

    private static final String BANK_CODE = "1001";
    private static final SecureRandom random = new SecureRandom();

    public String generate() {
        StringBuilder accountNumber = new StringBuilder(BANK_CODE);
        for (int i = 0; i < 12; i++) {
            accountNumber.append(random.nextInt(10));
        }
        return accountNumber.toString();
    }

    /**
     * Generates a 16-digit account number whose 5th digit encodes (user_id mod 5),
     * enabling O(1) shard resolution for destination accounts during transfers.
     * Format: 1001 + <shardDigit 0..4> + <11 random digits>
     */
    public String generateForUser(Long userId) {
        return generateForUser(userId, ShardResolver.DEFAULT_SHARD_COUNT);
    }

    public String generateForUser(Long userId, int shardCount) {
        if (userId == null) {
            return generate();
        }
        int shard = ShardResolver.shardForUserId(userId, shardCount);
        StringBuilder accountNumber = new StringBuilder(16);
        accountNumber.append(BANK_CODE).append(shard % 10);
        for (int i = 0; i < 11; i++) {
            accountNumber.append(random.nextInt(10));
        }
        return accountNumber.toString();
    }

    public static OptionalInt extractShard(String accountNumber, int shardCount) {
        int count = shardCount > 0 ? shardCount : ShardResolver.DEFAULT_SHARD_COUNT;
        if (accountNumber != null
                && accountNumber.length() == 16
                && accountNumber.startsWith(BANK_CODE)) {
            char shardChar = accountNumber.charAt(BANK_CODE.length());
            if (Character.isDigit(shardChar)) {
                int digit = shardChar - '0';
                if (digit >= 0 && digit < count) {
                    return OptionalInt.of(digit);
                }
            }
        }
        return OptionalInt.empty();
    }
}
