package com.digitalbanking.digital_banking_system.security;

import com.digitalbanking.digital_banking_system.entity.User;
import com.digitalbanking.digital_banking_system.repository.UserRepository;
import com.digitalbanking.digital_banking_system.sharding.EmailShardDirectory;
import com.digitalbanking.digital_banking_system.sharding.ShardContextHolder;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.core.userdetails.UsernameNotFoundException;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.Optional;

@Service
public class CustomUserDetailsService implements UserDetailsService {

    private final UserRepository userRepository;
    private EmailShardDirectory emailShardDirectory;

    public CustomUserDetailsService(UserRepository userRepository) {
        this.userRepository = userRepository;
    }

    @Autowired(required = false)
    public void setEmailShardDirectory(EmailShardDirectory emailShardDirectory) {
        this.emailShardDirectory = emailShardDirectory;
    }

    @Override
    public UserDetails loadUserByUsername(String username) throws UsernameNotFoundException {
        Optional<User> resolved = emailShardDirectory != null
                ? emailShardDirectory.findByEmail(username, userRepository, false)
                : userRepository.findByEmail(username);

        User user = resolved
                .orElseThrow(() -> new UsernameNotFoundException("User not found with email: " + username));

        if (user.getId() != null) {
            ShardContextHolder.setCurrentUserId(user.getId());
        }

        // Return a detached Redis-session-safe User snapshot without lazy JPA collections
        return User.builder()
                .id(user.getId())
                .email(user.getEmail())
                .password(user.getPassword())
                .firstName(user.getFirstName())
                .lastName(user.getLastName())
                .phone(user.getPhone())
                .role(user.getRole())
                .status(user.getStatus())
                .accounts(new ArrayList<>())
                .createdAt(user.getCreatedAt())
                .updatedAt(user.getUpdatedAt())
                .build();
    }
}
