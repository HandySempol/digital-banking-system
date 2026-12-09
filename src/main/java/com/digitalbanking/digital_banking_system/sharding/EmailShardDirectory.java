package com.digitalbanking.digital_banking_system.sharding;

import com.digitalbanking.digital_banking_system.entity.User;
import com.digitalbanking.digital_banking_system.repository.UserRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Resolves email -> user_id (and therefore shard = user_id mod 5) for login/auth flows.
 * Backed by Redis (shared across auth1, auth2, and app1..app5) with an in-memory fallback
 * when Redis is disabled (e.g. unit tests).
 */
@Component
public class EmailShardDirectory {

    private static final Logger log = LoggerFactory.getLogger(EmailShardDirectory.class);
    private static final String REDIS_KEY_PREFIX = "digitalbank:shard:email:";
    private static final Duration CACHE_TTL = Duration.ofDays(7);

    private final StringRedisTemplate redisTemplate;
    private final boolean shardingEnabled;
    private final int shardCount;
    private final Map<String, Long> localFallback = new ConcurrentHashMap<>();

    public EmailShardDirectory(
            @Autowired(required = false) StringRedisTemplate redisTemplate,
            @Value("${app.sharding.enabled:true}") boolean shardingEnabled,
            @Value("${app.sharding.count:5}") int shardCount) {
        this.redisTemplate = redisTemplate;
        this.shardingEnabled = shardingEnabled;
        this.shardCount = shardCount > 0 ? shardCount : ShardResolver.DEFAULT_SHARD_COUNT;
    }

    public boolean isShardingEnabled() {
        return shardingEnabled;
    }

    public int getShardCount() {
        return shardCount;
    }

    public void rememberUser(String email, Long userId) {
        if (email == null || email.isBlank() || userId == null) {
            return;
        }
        String normalized = normalize(email);
        localFallback.put(normalized, userId);
        if (redisTemplate != null) {
            try {
                redisTemplate.opsForValue().set(REDIS_KEY_PREFIX + normalized, String.valueOf(userId), CACHE_TTL);
            } catch (Exception e) {
                log.debug("Redis email-shard cache unavailable, using local fallback: {}", e.getMessage());
            }
        }
    }

    public Optional<Long> lookupCachedUserId(String email) {
        if (email == null || email.isBlank()) {
            return Optional.empty();
        }
        String normalized = normalize(email);
        if (redisTemplate != null) {
            try {
                String raw = redisTemplate.opsForValue().get(REDIS_KEY_PREFIX + normalized);
                if (raw != null && !raw.isBlank()) {
                    long uid = Long.parseLong(raw.trim());
                    localFallback.put(normalized, uid);
                    return Optional.of(uid);
                }
            } catch (Exception e) {
                log.debug("Redis email-shard lookup skipped: {}", e.getMessage());
            }
        }
        return Optional.ofNullable(localFallback.get(normalized));
    }

    /**
     * Finds a user by email across shards:
     * 1. Cached user_id -> direct hit on (user_id mod 5)
     * 2. Deterministic email shard -> direct hit on registration shard
     * 3. Fallback probe across remaining shards (supports pre-seeded SQL users)
     */
    public Optional<User> findByEmail(String email, UserRepository userRepository, boolean forceWrite) {
        if (email == null || email.isBlank()) {
            return Optional.empty();
        }
        if (!shardingEnabled) {
            Optional<User> found = userRepository.findByEmail(email);
            found.ifPresent(u -> rememberUser(u.getEmail(), u.getId()));
            return found;
        }

        int candidateShard = lookupCachedUserId(email)
                .map(uid -> ShardResolver.shardForUserId(uid, shardCount))
                .orElseGet(() -> ShardResolver.shardForEmail(email, shardCount));

        Optional<User> primaryHit = ShardContextHolder.executeOnShard(
                candidateShard, forceWrite, () -> userRepository.findByEmail(email));
        if (primaryHit.isPresent()) {
            User user = primaryHit.get();
            rememberUser(user.getEmail(), user.getId());
            ShardContextHolder.setCurrentUserId(user.getId(), shardCount);
            return primaryHit;
        }

        for (int shard = 0; shard < shardCount; shard++) {
            if (shard == candidateShard) {
                continue;
            }
            Optional<User> fallbackHit = ShardContextHolder.executeOnShard(
                    shard, forceWrite, () -> userRepository.findByEmail(email));
            if (fallbackHit.isPresent()) {
                User user = fallbackHit.get();
                rememberUser(user.getEmail(), user.getId());
                ShardContextHolder.setCurrentUserId(user.getId(), shardCount);
                return fallbackHit;
            }
        }
        return Optional.empty();
    }

    public boolean existsByPhoneAcrossShards(String phone, int preferredShard, UserRepository userRepository) {
        if (phone == null || phone.isBlank()) {
            return false;
        }
        if (!shardingEnabled) {
            return userRepository.existsByPhone(phone);
        }
        if (ShardContextHolder.executeOnShard(preferredShard, true, () -> userRepository.existsByPhone(phone))) {
            return true;
        }
        for (int shard = 0; shard < shardCount; shard++) {
            if (shard != preferredShard
                    && ShardContextHolder.executeOnShard(shard, true, () -> userRepository.existsByPhone(phone))) {
                return true;
            }
        }
        return false;
    }

    private String normalize(String email) {
        return email.trim().toLowerCase(Locale.ROOT);
    }
}
