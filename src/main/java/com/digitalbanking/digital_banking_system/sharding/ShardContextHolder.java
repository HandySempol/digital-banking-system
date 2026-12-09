package com.digitalbanking.digital_banking_system.sharding;

import java.util.function.Supplier;

/**
 * Thread-local context holding the active shard (0..4) and user_id for the current request
 * or sub-transaction so Hibernate StatementInspector can attach ProxySQL routing comments.
 */
public final class ShardContextHolder {

    private static final ThreadLocal<Integer> CURRENT_SHARD = new ThreadLocal<>();
    private static final ThreadLocal<Long> CURRENT_USER_ID = new ThreadLocal<>();
    private static final ThreadLocal<Boolean> FORCE_WRITE = new ThreadLocal<>();
    private static final ThreadLocal<Integer> LAST_USED_SHARD = new ThreadLocal<>();

    private ShardContextHolder() {
    }

    public static void setCurrentUserId(Long userId) {
        setCurrentUserId(userId, ShardResolver.DEFAULT_SHARD_COUNT);
    }

    public static void setCurrentUserId(Long userId, int shardCount) {
        if (userId == null) {
            return;
        }
        int shard = ShardResolver.shardForUserId(userId, shardCount);
        CURRENT_USER_ID.set(userId);
        CURRENT_SHARD.set(shard);
        LAST_USED_SHARD.set(shard);
    }

    public static void setCurrentShard(Integer shardIndex) {
        CURRENT_SHARD.set(shardIndex);
        if (shardIndex != null) {
            LAST_USED_SHARD.set(shardIndex);
        }
    }

    public static Integer getCurrentShard() {
        return CURRENT_SHARD.get();
    }

    public static Long getCurrentUserId() {
        return CURRENT_USER_ID.get();
    }

    public static Integer getLastUsedShard() {
        Integer active = CURRENT_SHARD.get();
        return active != null ? active : LAST_USED_SHARD.get();
    }

    public static void setForceWrite(boolean forceWrite) {
        FORCE_WRITE.set(forceWrite);
    }

    public static boolean isForceWrite() {
        return Boolean.TRUE.equals(FORCE_WRITE.get());
    }

    public static <T> T executeOnShard(int shardIndex, boolean forceWrite, Supplier<T> action) {
        Integer prevShard = CURRENT_SHARD.get();
        Long prevUser = CURRENT_USER_ID.get();
        Boolean prevForceWrite = FORCE_WRITE.get();
        try {
            CURRENT_SHARD.set(shardIndex);
            LAST_USED_SHARD.set(shardIndex);
            if (prevUser != null && ShardResolver.shardForUserId(prevUser) != shardIndex) {
                CURRENT_USER_ID.remove();
            }
            FORCE_WRITE.set(forceWrite);
            return action.get();
        } finally {
            restore(CURRENT_SHARD, prevShard);
            restore(CURRENT_USER_ID, prevUser);
            restore(FORCE_WRITE, prevForceWrite);
        }
    }

    public static <T> T executeOnShard(int shardIndex, Supplier<T> action) {
        return executeOnShard(shardIndex, isForceWrite(), action);
    }

    public static void runOnShard(int shardIndex, boolean forceWrite, Runnable action) {
        executeOnShard(shardIndex, forceWrite, () -> {
            action.run();
            return null;
        });
    }

    public static void clear() {
        CURRENT_SHARD.remove();
        CURRENT_USER_ID.remove();
        FORCE_WRITE.remove();
        LAST_USED_SHARD.remove();
    }

    private static <T> void restore(ThreadLocal<T> holder, T value) {
        if (value == null) {
            holder.remove();
        } else {
            holder.set(value);
        }
    }
}
