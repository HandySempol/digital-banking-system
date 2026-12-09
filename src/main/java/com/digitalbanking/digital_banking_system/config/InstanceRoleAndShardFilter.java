package com.digitalbanking.digital_banking_system.config;

import com.digitalbanking.digital_banking_system.entity.User;
import com.digitalbanking.digital_banking_system.sharding.ShardContextHolder;
import com.digitalbanking.digital_banking_system.sharding.ShardResolver;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.lang.NonNull;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.util.Locale;

/**
 * Enforces separation between Login Server instances (APP_INSTANCE_ROLE=auth, e.g. pc1-auth1..2)
 * and Application Server instances (APP_INSTANCE_ROLE=app, e.g. pc1-app1..5), initializes
 * user_id mod 5 ShardContext from Redis/JWT SecurityContext, and attaches diagnostic headers.
 */
@Component
public class InstanceRoleAndShardFilter extends OncePerRequestFilter {

    private final String instanceName;
    private final String instanceRole;
    private final int shardCount;

    public InstanceRoleAndShardFilter(
            @Value("${app.instance.name:local-node}") String instanceName,
            @Value("${app.instance.role:all}") String instanceRole,
            @Value("${app.sharding.count:5}") int shardCount) {
        this.instanceName = instanceName;
        this.instanceRole = instanceRole != null ? instanceRole.trim().toLowerCase(Locale.ROOT) : "all";
        this.shardCount = shardCount > 0 ? shardCount : ShardResolver.DEFAULT_SHARD_COUNT;
    }

    @Override
    protected void doFilterInternal(
            @NonNull HttpServletRequest request,
            @NonNull HttpServletResponse response,
            @NonNull FilterChain filterChain) throws ServletException, IOException {

        response.setHeader("X-Instance-Name", instanceName);
        response.setHeader("X-Instance-Role", instanceRole);

        String path = request.getRequestURI();
        String method = request.getMethod();

        if (!isAllowedForRole(path, method)) {
            writeRoleViolationResponse(request, response);
            return;
        }

        try {
            Authentication auth = SecurityContextHolder.getContext().getAuthentication();
            if (auth != null && auth.getPrincipal() instanceof User user && user.getId() != null) {
                ShardContextHolder.setCurrentUserId(user.getId(), shardCount);
                int shard = ShardResolver.shardForUserId(user.getId(), shardCount);
                response.setHeader("X-Database-Shard", ShardResolver.shardName(shard));
            }

            filterChain.doFilter(request, response);

            Integer usedShard = ShardContextHolder.getLastUsedShard();
            if (usedShard != null && !response.isCommitted()) {
                response.setHeader("X-Database-Shard", ShardResolver.shardName(usedShard));
            }
        } finally {
            ShardContextHolder.clear();
        }
    }

    private boolean isAllowedForRole(String path, String method) {
        if ("all".equals(instanceRole) || isSharedInfrastructurePath(path)) {
            return true;
        }
        if ("auth".equals(instanceRole)) {
            return "/".equals(path)
                    || path.startsWith("/login")
                    || path.startsWith("/logout")
                    || path.startsWith("/register")
                    || path.startsWith("/api/v1/auth");
        }
        if ("app".equals(instanceRole)) {
            if (path.startsWith("/api/v1/auth")) {
                return false;
            }
            if (("POST".equalsIgnoreCase(method))
                    && (path.equals("/login") || path.equals("/register"))) {
                return false;
            }
            return true;
        }
        return true;
    }

    private boolean isSharedInfrastructurePath(String path) {
        return path.equals("/healthz")
                || path.startsWith("/actuator")
                || path.startsWith("/css/")
                || path.startsWith("/js/")
                || path.startsWith("/images/")
                || path.equals("/favicon.ico")
                || path.startsWith("/error");
    }

    private void writeRoleViolationResponse(HttpServletRequest request, HttpServletResponse response) throws IOException {
        response.setStatus(HttpServletResponse.SC_FORBIDDEN);
        String msg = "auth".equals(instanceRole)
                ? "This node (" + instanceName + ") is a dedicated Login/Auth Server; route banking traffic to App Servers."
                : "This node (" + instanceName + ") is an Application Server; route authentication traffic to Auth Servers.";
        if (request.getRequestURI().startsWith("/api/")) {
            response.setContentType("application/json");
            response.getWriter().write("{\"success\":false,\"message\":\"" + msg + "\"}");
        } else {
            response.setContentType("text/plain;charset=UTF-8");
            response.getWriter().write(msg);
        }
    }
}
