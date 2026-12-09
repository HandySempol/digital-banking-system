package com.digitalbanking.digital_banking_system.controller;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Lightweight health check endpoint used by Nginx Load Balancer (pc1-lb / pc2-lb),
 * Docker container healthchecks, and Autoscaler readiness probes.
 */
@RestController
public class HealthCheckController {

    private final String instanceName;
    private final String instanceRole;
    private final boolean shardingEnabled;
    private final int shardCount;

    public HealthCheckController(
            @Value("${app.instance.name:local-node}") String instanceName,
            @Value("${app.instance.role:all}") String instanceRole,
            @Value("${app.sharding.enabled:true}") boolean shardingEnabled,
            @Value("${app.sharding.count:5}") int shardCount) {
        this.instanceName = instanceName;
        this.instanceRole = instanceRole;
        this.shardingEnabled = shardingEnabled;
        this.shardCount = shardCount;
    }

    @GetMapping("/healthz")
    public ResponseEntity<Map<String, Object>> healthz() {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("status", "UP");
        payload.put("instance", instanceName);
        payload.put("role", instanceRole);
        payload.put("shardingEnabled", shardingEnabled);
        payload.put("shardCount", shardCount);
        payload.put("timestamp", Instant.now().toString());
        return ResponseEntity.ok(payload);
    }
}
