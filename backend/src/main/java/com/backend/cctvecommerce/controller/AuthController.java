package com.backend.cctvecommerce.controller;

import com.backend.cctvecommerce.dto.user.AuthResponse;
import com.backend.cctvecommerce.dto.user.UserLoginRequest;
import com.backend.cctvecommerce.dto.user.UserRegisterRequest;
import com.backend.cctvecommerce.dto.user.GoogleLoginRequest;
import com.backend.cctvecommerce.dto.user.ForgotPasswordRequest;
import com.backend.cctvecommerce.entity.User;
import com.backend.cctvecommerce.repository.UserRepository;
import com.backend.cctvecommerce.security.JwtTokenProvider;
import com.google.api.client.googleapis.auth.oauth2.GoogleIdToken;
import com.google.api.client.googleapis.auth.oauth2.GoogleIdTokenVerifier;
import com.google.api.client.http.javanet.NetHttpTransport;
import com.google.api.client.json.gson.GsonFactory;
import jakarta.annotation.PostConstruct;
import jakarta.validation.Valid;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.web.bind.annotation.*;

import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

@RestController
@RequestMapping("/api/auth")
public class AuthController {

    @Value("${google.client.id:}")
    private String googleClientId;

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private PasswordEncoder passwordEncoder;

    @Autowired
    private JwtTokenProvider tokenProvider;

    private final NetHttpTransport transport = new NetHttpTransport();
    private final GsonFactory jsonFactory = new GsonFactory();
    private volatile GoogleIdTokenVerifier googleVerifier;

    @PostConstruct
    public void initGoogleVerifierAsync() {
        String trimmedClientId = googleClientId != null ? googleClientId.trim() : "";
        if (trimmedClientId.isEmpty()) {
            return;
        }
        GoogleIdTokenVerifier verifier = getGoogleVerifier();
        CompletableFuture.runAsync(() -> {
            try {
                verifier.getPublicKeysManager().refresh();
            } catch (Exception ignored) {
                // Non-fatal: certs will be fetched lazily on first Google login
            }
        });
    }

    private synchronized GoogleIdTokenVerifier getGoogleVerifier() {
        if (googleVerifier == null) {
            String trimmedClientId = googleClientId != null ? googleClientId.trim() : "";
            if (trimmedClientId.isEmpty()) {
                throw new IllegalStateException("Google Client ID is not configured on the server.");
            }
            googleVerifier = new GoogleIdTokenVerifier.Builder(transport, jsonFactory)
                    .setAudience(Collections.singletonList(trimmedClientId))
                    .build();
        }
        return googleVerifier;
    }

    private List<User> findMatchingUsersByEmail(String rawEmail) {
        if (rawEmail == null) {
            return Collections.emptyList();
        }
        String trimmed = rawEmail.trim();
        if (trimmed.isEmpty()) {
            return Collections.emptyList();
        }
        List<User> matches = userRepository.findAllMatchingEmail(trimmed);
        if (matches != null && !matches.isEmpty()) {
            return matches;
        }
        User exact = userRepository.findByEmail(trimmed);
        if (exact != null) {
            return Collections.singletonList(exact);
        }
        List<User> fallback = userRepository.findAllByEmailIgnoreCase(trimmed);
        return fallback != null ? fallback : Collections.emptyList();
    }

    private User findUserByEmail(String rawEmail) {
        List<User> matches = findMatchingUsersByEmail(rawEmail);
        return matches.isEmpty() ? null : matches.get(0);
    }

    private boolean isBcryptHash(String password) {
        return password != null
                && (password.startsWith("$2a$") || password.startsWith("$2b$") || password.startsWith("$2y$"));
    }

    private boolean matchesAndUpgradePassword(User user, String rawPassword) {
        String stored = user.getPassword();
        if (stored == null || stored.isEmpty() || rawPassword == null) {
            return false;
        }
        if (isBcryptHash(stored)) {
            return passwordEncoder.matches(rawPassword, stored);
        }
        // Fallback for manually seeded/unmigrated plaintext rows in DB
        boolean plaintextMatches = java.security.MessageDigest.isEqual(
                stored.getBytes(java.nio.charset.StandardCharsets.UTF_8),
                rawPassword.getBytes(java.nio.charset.StandardCharsets.UTF_8)
        );
        if (plaintextMatches) {
            user.setPassword(passwordEncoder.encode(rawPassword));
            user.setRole(normalizeRole(user.getRole()));
            userRepository.save(user);
        }
        return plaintextMatches;
    }

    private String normalizeRole(String rawRole) {
        if (rawRole == null || rawRole.trim().isEmpty()) {
            return "ROLE_USER";
        }
        String upper = rawRole.trim().toUpperCase();
        return upper.startsWith("ROLE_") ? upper : "ROLE_" + upper;
    }

    private String generateUserJwt(User user) {
        String role = normalizeRole(user.getRole());
        String password = user.getPassword() != null ? user.getPassword() : "";
        return tokenProvider.generateToken(
                new org.springframework.security.core.userdetails.User(
                        user.getEmail().trim(),
                        password,
                        Collections.singletonList(new SimpleGrantedAuthority(role))
                )
        );
    }

    @GetMapping("/oauth-config")
    public ResponseEntity<Map<String, String>> getOAuthConfig() {
        String trimmedClientId = googleClientId != null ? googleClientId.trim() : "";
        return ResponseEntity.ok()
                .cacheControl(CacheControl.maxAge(1, TimeUnit.HOURS).cachePublic())
                .body(Collections.singletonMap("googleClientId", trimmedClientId));
    }

    @PostMapping("/register")
    public ResponseEntity<?> registerUser(@RequestBody @Valid UserRegisterRequest request) {
        String rawEmail = request.getEmail();
        String cleanEmail = rawEmail != null ? rawEmail.trim().toLowerCase() : "";

        if (findUserByEmail(cleanEmail) != null || findUserByEmail(rawEmail) != null) {
            return ResponseEntity.badRequest().body("Email address already in use.");
        }

        User user = new User();
        user.setEmail(cleanEmail);
        user.setFullName(request.getFullName() != null ? request.getFullName().trim() : "");
        user.setPassword(passwordEncoder.encode(request.getPassword()));

        // Handle role assignment (accept valid roles directly; default to ROLE_USER)
        String requestedRole = request.getRole();
        if (requestedRole == null || requestedRole.trim().isEmpty()) {
            user.setRole("ROLE_USER");
        } else {
            String roleNorm = requestedRole.trim().toUpperCase();
            if ("ADMIN".equals(roleNorm) || "ROLE_ADMIN".equals(roleNorm)) {
                user.setRole("ROLE_ADMIN");
            } else {
                user.setRole("ROLE_USER");
            }
        }

        user.setPhoneNumber(request.getPhoneNumber());
        user.setAddress(request.getAddress());
        user.setCity(request.getCity());
        user.setState(request.getState());
        user.setPostalCode(request.getPostalCode());
        user.setCountry(request.getCountry());

        User savedUser = userRepository.save(user);

        // Generate token for auto login
        String token = generateUserJwt(savedUser);

        return ResponseEntity.ok(new AuthResponse(token, savedUser));
    }

    @GetMapping("/ping")
    public ResponseEntity<String> ping() {
        return ResponseEntity.ok("pong");
    }

    @PostMapping("/login")
    public ResponseEntity<?> loginUser(@RequestBody @Valid UserLoginRequest request) {
        List<User> candidates = findMatchingUsersByEmail(request.getEmail());
        if (candidates.isEmpty()) {
            return ResponseEntity.badRequest().body("User not found.");
        }

        User matchedUser = null;
        for (User candidate : candidates) {
            if (matchesAndUpgradePassword(candidate, request.getPassword())) {
                matchedUser = candidate;
                break;
            }
        }

        if (matchedUser == null) {
            throw new org.springframework.security.authentication.BadCredentialsException("Invalid email or password.");
        }

        String normalizedRole = normalizeRole(matchedUser.getRole());
        org.springframework.security.core.userdetails.User principal =
                new org.springframework.security.core.userdetails.User(
                        matchedUser.getEmail().trim(),
                        matchedUser.getPassword() != null ? matchedUser.getPassword() : "",
                        Collections.singletonList(new SimpleGrantedAuthority(normalizedRole))
                );
        Authentication authentication = new UsernamePasswordAuthenticationToken(
                principal, null, principal.getAuthorities()
        );
        SecurityContextHolder.getContext().setAuthentication(authentication);
        String jwt = tokenProvider.generateToken(authentication);

        return ResponseEntity.ok(new AuthResponse(jwt, matchedUser));
    }

    @PostMapping("/google")
    public ResponseEntity<?> googleLogin(@RequestBody @Valid GoogleLoginRequest request) {
        String trimmedClientId = googleClientId != null ? googleClientId.trim() : "";
        if (trimmedClientId.isEmpty()) {
            return ResponseEntity.internalServerError().body("Google Client ID is not configured on the server.");
        }

        try {
            GoogleIdTokenVerifier verifier;
            try {
                verifier = getGoogleVerifier();
            } catch (IllegalStateException ise) {
                return ResponseEntity.internalServerError().body(ise.getMessage());
            }

            GoogleIdToken idToken = verifier.verify(request.getIdToken());
            if (idToken == null) {
                return ResponseEntity.badRequest().body("Invalid Google ID Token.");
            }

            GoogleIdToken.Payload payload = idToken.getPayload();
            String email = payload.getEmail() != null ? payload.getEmail().trim().toLowerCase() : "";
            if (email.isEmpty()) {
                return ResponseEntity.badRequest().body("Google account email is unavailable.");
            }
            String name = (String) payload.get("name");
            if (name == null || name.isEmpty()) {
                name = (String) payload.get("given_name");
            }
            if (name == null || name.isEmpty()) {
                name = email.split("@")[0];
            }
            String pictureUrl = (String) payload.get("picture");

            // Find or create user
            User user = findUserByEmail(email);
            if (user == null) {
                user = new User();
                user.setEmail(email);
                user.setFullName(name);
                user.setRole("ROLE_USER");
                if (pictureUrl != null && !pictureUrl.isBlank()) {
                    user.setProfilePictureUrl(pictureUrl);
                }
                // Generate a random secure password since they log in via OAuth
                user.setPassword(passwordEncoder.encode(java.util.UUID.randomUUID().toString()));
                user = userRepository.save(user);
            } else {
                boolean updated = false;
                if (user.getRole() == null || user.getRole().trim().isEmpty()) {
                    user.setRole("ROLE_USER");
                    updated = true;
                }
                if ((user.getProfilePictureUrl() == null || user.getProfilePictureUrl().isBlank())
                        && pictureUrl != null && !pictureUrl.isBlank()) {
                    user.setProfilePictureUrl(pictureUrl);
                    updated = true;
                }
                if (updated) {
                    user = userRepository.save(user);
                }
            }

            // Generate JWT token
            String jwtToken = generateUserJwt(user);

            return ResponseEntity.ok(new AuthResponse(jwtToken, user));

        } catch (Exception e) {
            return ResponseEntity.badRequest().body("Google token verification failed: " + e.getMessage());
        }
    }

    @PostMapping("/forgot-password")
    public ResponseEntity<?> forgotPassword(@RequestBody @Valid ForgotPasswordRequest request) {
        List<User> matches = findMatchingUsersByEmail(request.getEmail());
        if (matches.isEmpty()) {
            return ResponseEntity.badRequest().body("Email address is not registered.");
        }

        String encoded = passwordEncoder.encode(request.getNewPassword());
        for (User user : matches) {
            user.setPassword(encoded);
            user.setResetToken(null);
            user.setResetTokenExpiry(null);
            userRepository.save(user);
        }

        return ResponseEntity.ok("Password has been reset successfully.");
    }
}
