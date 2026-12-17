package com.backend.cctvecommerce.config;

import com.backend.cctvecommerce.entity.User;
import com.backend.cctvecommerce.repository.UserRepository;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.concurrent.CompletableFuture;

@Component
public class PasswordMigrator {

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private PasswordEncoder passwordEncoder;

    @EventListener(ApplicationReadyEvent.class)
    public void runAfterStartup() {
        CompletableFuture.runAsync(this::migrateUsers);
    }

    public void migrateUsers() {
        try {
            System.out.println("Starting password security migration check...");
            List<User> users = userRepository.findAll();
            int migratedCount = 0;

            for (User user : users) {
                boolean changed = false;
                String password = user.getPassword();
                // BCrypt hashes are 60 characters long and start with $2a$, $2b$, or $2y$
                if (password != null && !password.startsWith("$2a$") && !password.startsWith("$2b$") && !password.startsWith("$2y$")) {
                    String hashedPassword = passwordEncoder.encode(password);
                    user.setPassword(hashedPassword);
                    migratedCount++;
                    changed = true;
                    System.out.println("Migrated plaintext password for user: " + user.getEmail());
                }

                String currentRole = user.getRole();
                if (currentRole == null || currentRole.trim().isEmpty()) {
                    user.setRole("ROLE_USER");
                    changed = true;
                } else {
                    String roleUpper = currentRole.trim().toUpperCase();
                    if (!roleUpper.startsWith("ROLE_")) {
                        roleUpper = "ROLE_" + roleUpper;
                    }
                    if (!roleUpper.equals(currentRole)) {
                        user.setRole(roleUpper);
                        changed = true;
                    }
                }

                if (changed) {
                    userRepository.save(user);
                }
            }
            System.out.println("Password security migration check finished. Migrated users: " + migratedCount);
        } catch (Exception e) {
            System.err.println("Password security migration check skipped/failed: " + e.getMessage());
        }
    }
}
