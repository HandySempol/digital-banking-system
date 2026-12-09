package com.digitalbanking.digital_banking_system.service.impl;

import com.digitalbanking.digital_banking_system.entity.AuditLog;
import com.digitalbanking.digital_banking_system.entity.User;
import com.digitalbanking.digital_banking_system.repository.AuditLogRepository;
import com.digitalbanking.digital_banking_system.repository.UserRepository;
import com.digitalbanking.digital_banking_system.service.AuditService;
import com.digitalbanking.digital_banking_system.sharding.ShardContextHolder;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

import java.util.List;

@Service
@Transactional
public class AuditServiceImpl implements AuditService {

    private final AuditLogRepository auditLogRepository;
    private UserRepository userRepository;

    public AuditServiceImpl(AuditLogRepository auditLogRepository) {
        this.auditLogRepository = auditLogRepository;
    }

    @Autowired(required = false)
    public void setUserRepository(UserRepository userRepository) {
        this.userRepository = userRepository;
    }

    @Override
    public void log(User user, String action, String entityType, Long entityId,
                    String oldValue, String newValue, String ipAddress) {
        User managedUser = user;
        if (user != null && user.getId() != null) {
            ShardContextHolder.setCurrentUserId(user.getId());
            if (userRepository != null) {
                managedUser = userRepository.getReferenceById(user.getId());
            }
        }

        AuditLog auditLog = AuditLog.builder()
                .user(managedUser)
                .action(action)
                .entityType(entityType)
                .entityId(entityId)
                .oldValue(oldValue)
                .newValue(newValue)
                .ipAddress(ipAddress)
                .build();

        auditLogRepository.save(auditLog);
    }

    @Override
    public void log(String action, String entityType, Long entityId) {
        log(action, entityType, entityId, null, null);
    }

    @Override
    public void log(String action, String entityType, Long entityId, String oldValue, String newValue) {
        User currentUser = getCurrentUser();
        String ipAddress = getClientIpAddress();
        log(currentUser, action, entityType, entityId, oldValue, newValue, ipAddress);
    }

    @Override
    @Transactional(readOnly = true)
    public List<AuditLog> getAuditLogsByUserId(Long userId) {
        ShardContextHolder.setCurrentUserId(userId);
        return auditLogRepository.findByUserId(userId);
    }

    @Override
    @Transactional(readOnly = true)
    public Page<AuditLog> getAuditLogsByUserId(Long userId, Pageable pageable) {
        ShardContextHolder.setCurrentUserId(userId);
        return auditLogRepository.findByUserId(userId, pageable);
    }

    @Override
    @Transactional(readOnly = true)
    public Page<AuditLog> getAllAuditLogs(Pageable pageable) {
        return auditLogRepository.findAllByOrderByCreatedAtDesc(pageable);
    }

    private User getCurrentUser() {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication != null && authentication.getPrincipal() instanceof User user) {
            return user;
        }
        return null;
    }

    private String getClientIpAddress() {
        try {
            ServletRequestAttributes attributes = (ServletRequestAttributes) RequestContextHolder.getRequestAttributes();
            if (attributes != null) {
                String xForwardedFor = attributes.getRequest().getHeader("X-Forwarded-For");
                if (xForwardedFor != null && !xForwardedFor.isEmpty()) {
                    return xForwardedFor.split(",")[0].trim();
                }
                return attributes.getRequest().getRemoteAddr();
            }
        } catch (Exception e) {
            // Ignore
        }
        return null;
    }
}
