package com.backend.cctvecommerce.security;

import com.backend.cctvecommerce.entity.User;
import com.backend.cctvecommerce.repository.UserRepository;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.core.userdetails.UsernameNotFoundException;
import org.springframework.stereotype.Service;

import java.util.Collections;
import java.util.List;

@Service
public class CustomUserDetailsService implements UserDetailsService {

    @Autowired
    private UserRepository userRepository;

    @Override
    public UserDetails loadUserByUsername(String email) throws UsernameNotFoundException {
        String cleanEmail = email != null ? email.trim() : "";
        User user = null;
        if (!cleanEmail.isEmpty()) {
            List<User> matches = userRepository.findAllMatchingEmail(cleanEmail);
            if (matches != null && !matches.isEmpty()) {
                user = matches.get(0);
            } else {
                user = userRepository.findByEmail(cleanEmail);
                if (user == null) {
                    List<User> fallback = userRepository.findAllByEmailIgnoreCase(cleanEmail);
                    if (fallback != null && !fallback.isEmpty()) {
                        user = fallback.get(0);
                    }
                }
            }
        }
        if (user == null) {
            throw new UsernameNotFoundException("User not found with email: " + email);
        }

        // Standardize role prefix if it is not present in database
        String roleName = user.getRole();
        if (roleName == null || roleName.trim().isEmpty()) {
            roleName = "ROLE_USER";
        } else {
            roleName = roleName.trim().toUpperCase();
            if (!roleName.startsWith("ROLE_")) {
                roleName = "ROLE_" + roleName;
            }
        }

        String password = user.getPassword() != null ? user.getPassword() : "";

        return new org.springframework.security.core.userdetails.User(
                user.getEmail().trim(),
                password,
                Collections.singletonList(new SimpleGrantedAuthority(roleName))
        );
    }
}
