package com.digitalbanking.digital_banking_system.sharding;

import com.digitalbanking.digital_banking_system.entity.User;
import org.hibernate.resource.jdbc.spi.StatementInspector;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.util.Locale;

/**
 * Hibernate StatementInspector that prepends a deterministic SQL routing hint comment
 * for ProxySQL Shard Router + Read/Write Split:
 *
 *   /* shard=<0..4>,rw=<w|r>,uid=<userId> *&#47; SELECT ...
 *
 * ProxySQL query rules match:
 *   ^/\* shard=0,rw=w -> Shard 1 Primary (id mod 5 = 0)
 *   ^/\* shard=0,rw=r -> Shard 1 Replica (id mod 5 = 0)
 *   ...
 *   ^/\* shard=4,rw=w -> Shard 5 Primary (id mod 5 = 4)
 *   ^/\* shard=4,rw=r -> Shard 5 Replica (id mod 5 = 4)
 */
public class ProxySqlShardStatementInspector implements StatementInspector {

    @Override
    public String inspect(String sql) {
        if (sql == null || sql.isBlank() || sql.startsWith("/* shard=")) {
            return sql;
        }

        Integer shard = ShardContextHolder.getCurrentShard();
        Long userId = ShardContextHolder.getCurrentUserId();

        if (shard == null) {
            User principalUser = resolveAuthenticatedUser();
            if (principalUser != null && principalUser.getId() != null) {
                userId = principalUser.getId();
                shard = ShardResolver.shardForUserId(userId);
            }
        }

        if (shard == null) {
            return sql;
        }

        String rwMode = isReadReplicaEligible(sql) ? "r" : "w";
        StringBuilder prefix = new StringBuilder(32);
        prefix.append("/* shard=").append(shard).append(",rw=").append(rwMode);
        if (userId != null) {
            prefix.append(",uid=").append(userId);
        }
        prefix.append(" */ ");
        return prefix.append(sql).toString();
    }

    private boolean isReadReplicaEligible(String sql) {
        if (ShardContextHolder.isForceWrite()) {
            return false;
        }
        boolean txActive = TransactionSynchronizationManager.isActualTransactionActive();
        boolean txReadOnly = TransactionSynchronizationManager.isCurrentTransactionReadOnly();
        // Inside a read-write @Transactional method, keep all reads on Primary to avoid replication lag & preserve locks
        if (txActive && !txReadOnly) {
            return false;
        }

        String upper = sql.stripLeading().toUpperCase(Locale.ROOT);
        if (!upper.startsWith("SELECT")) {
            return false;
        }
        return !upper.contains(" FOR UPDATE")
                && !upper.contains(" FOR SHARE")
                && !upper.contains(" LOCK IN SHARE MODE");
    }

    private User resolveAuthenticatedUser() {
        try {
            Authentication auth = SecurityContextHolder.getContext().getAuthentication();
            if (auth != null && auth.getPrincipal() instanceof User user) {
                return user;
            }
        } catch (Exception ignored) {
        }
        return null;
    }
}
