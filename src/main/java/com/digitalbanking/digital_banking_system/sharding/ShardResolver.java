package com.digitalbanking.digital_banking_system.sharding;

import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.zip.CRC32;

/**
 * Deterministic shard calculation following the PDF architecture rule:
 *   user_id mod 5 ->
 *     0 -> Shard 1 (s1)
 *     1 -> Shard 2 (s2)
 *     2 -> Shard 3 (s3)
 *     3 -> Shard 4 (s4)
 *     4 -> Shard 5 (s5)
 */
public final class ShardResolver {

    public static final int DEFAULT_SHARD_COUNT = 5;

    private ShardResolver() {
    }

    public static int shardForUserId(long userId) {
        return shardForUserId(userId, DEFAULT_SHARD_COUNT);
    }

    public static int shardForUserId(long userId, int shardCount) {
        int count = shardCount > 0 ? shardCount : DEFAULT_SHARD_COUNT;
        return (int) Math.floorMod(userId, count);
    }

    /**
     * Deterministically selects the initial shard (0..4) for a new user's email during registration.
     * Combined with MySQL auto_increment_increment = 5 and shard-specific auto_increment_offset,
     * the generated user_id satisfies (user_id mod 5 == initialShard).
     */
    public static int shardForEmail(String email) {
        return shardForEmail(email, DEFAULT_SHARD_COUNT);
    }

    public static int shardForEmail(String email, int shardCount) {
        int count = shardCount > 0 ? shardCount : DEFAULT_SHARD_COUNT;
        if (email == null || email.isBlank()) {
            return 0;
        }
        String normalized = email.trim().toLowerCase(Locale.ROOT);
        CRC32 crc32 = new CRC32();
        crc32.update(normalized.getBytes(StandardCharsets.UTF_8));
        return (int) Math.floorMod(crc32.getValue(), count);
    }

    /**
     * Human-readable shard name matching PDF 1 diagram:
     * mod 0 -> shard-1, mod 1 -> shard-2, ..., mod 4 -> shard-5.
     */
    public static String shardName(int shardIndex) {
        return "shard-" + (shardIndex + 1);
    }
}
