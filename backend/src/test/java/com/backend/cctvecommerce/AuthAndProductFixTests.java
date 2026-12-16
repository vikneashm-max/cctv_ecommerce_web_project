package com.backend.cctvecommerce;

import com.backend.cctvecommerce.controller.AuthController;
import com.backend.cctvecommerce.dto.admin.AdminProductRequest;
import com.backend.cctvecommerce.dto.user.AuthResponse;
import com.backend.cctvecommerce.dto.user.UserLoginRequest;
import com.backend.cctvecommerce.dto.user.UserRegisterRequest;
import com.backend.cctvecommerce.entity.Product;
import com.backend.cctvecommerce.entity.User;
import com.backend.cctvecommerce.repository.ProductRepository;
import com.backend.cctvecommerce.repository.UserRepository;
import com.backend.cctvecommerce.security.CustomUserDetailsService;
import com.backend.cctvecommerce.security.JwtTokenProvider;
import com.backend.cctvecommerce.service.admin.AdminProductService;
import com.backend.cctvecommerce.service.user.UserProductService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.domain.Sort;
import org.springframework.http.ResponseEntity;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class AuthAndProductFixTests {

    @Mock
    private AuthenticationManager authenticationManager;

    @Mock
    private UserRepository userRepository;

    @Mock
    private ProductRepository productRepository;

    @Mock
    private PasswordEncoder passwordEncoder;

    private JwtTokenProvider tokenProvider;

    @InjectMocks
    private AuthController authController;

    @InjectMocks
    private CustomUserDetailsService customUserDetailsService;

    @InjectMocks
    private AdminProductService adminProductService;

    @InjectMocks
    private UserProductService userProductService;

    @BeforeEach
    void setUp() {
        tokenProvider = new JwtTokenProvider();
        // 32-byte base64 key for HS256
        ReflectionTestUtils.setField(tokenProvider, "jwtSecret", "MDEyMzQ1Njc4OWFiY2RlZjAxMjM0NTY3ODlhYmNkZWY=");
        ReflectionTestUtils.setField(tokenProvider, "jwtExpirationInMs", 86400000L);
        tokenProvider.init();

        ReflectionTestUtils.setField(authController, "tokenProvider", tokenProvider);
        ReflectionTestUtils.setField(authController, "googleClientId", "test-google-client-id.apps.googleusercontent.com");
    }

    @Test
    void oauthConfigEndpointReturnsCachedClientId() {
        ResponseEntity<Map<String, String>> response = authController.getOAuthConfig();
        assertEquals(200, response.getStatusCode().value());
        assertNotNull(response.getBody());
        assertEquals("test-google-client-id.apps.googleusercontent.com", response.getBody().get("googleClientId"));
        assertNotNull(response.getHeaders().getCacheControl());
    }

    @Test
    void loginHandlesMixedCaseAndDuplicateCaseVariantUsersSafely() {
        User dbUser = new User();
        dbUser.setId(1L);
        dbUser.setEmail("Admin@Example.com");
        dbUser.setPassword("$2a$10$hashed");
        dbUser.setRole("ADMIN");
        dbUser.setFullName("Admin User");

        when(userRepository.findByEmail("admin@example.com")).thenReturn(null);
        when(userRepository.findAllByEmailIgnoreCase("admin@example.com"))
                .thenReturn(Arrays.asList(dbUser));

        UserDetails principal = new org.springframework.security.core.userdetails.User(
                dbUser.getEmail(),
                dbUser.getPassword(),
                Collections.singletonList(new SimpleGrantedAuthority("ROLE_ADMIN"))
        );
        Authentication auth = new UsernamePasswordAuthenticationToken(principal, null, principal.getAuthorities());
        when(authenticationManager.authenticate(any())).thenReturn(auth);

        UserLoginRequest req = new UserLoginRequest();
        req.setEmail("  admin@example.com  ");
        req.setPassword("secret123");

        ResponseEntity<?> res = authController.loginUser(req);
        assertEquals(200, res.getStatusCode().value());
        assertInstanceOf(AuthResponse.class, res.getBody());
        AuthResponse body = (AuthResponse) res.getBody();
        assertEquals("ROLE_ADMIN", body.getRole());
        assertTrue(tokenProvider.validateToken(body.getToken()));
        assertEquals("Admin@Example.com", tokenProvider.getUsernameFromJWT(body.getToken()));
    }

    @Test
    void registerNormalizesEmailAndGeneratesValidJwt() {
        when(userRepository.findByEmail(any())).thenReturn(null);
        when(userRepository.findAllByEmailIgnoreCase(any())).thenReturn(Collections.emptyList());
        when(passwordEncoder.encode("password123")).thenReturn("$2a$10$encoded");
        when(userRepository.save(any(User.class))).thenAnswer(inv -> {
            User u = inv.getArgument(0);
            u.setId(42L);
            return u;
        });

        UserRegisterRequest req = new UserRegisterRequest();
        req.setEmail("  NewUser@Example.com ");
        req.setFullName(" New User ");
        req.setPassword("password123");
        req.setRole("USER");

        ResponseEntity<?> res = authController.registerUser(req);
        assertEquals(200, res.getStatusCode().value());
        AuthResponse body = (AuthResponse) res.getBody();
        assertNotNull(body);
        assertEquals("newuser@example.com", body.getEmail());
        assertEquals("ROLE_USER", body.getRole());
        assertTrue(tokenProvider.validateToken(body.getToken()));
    }

    @Test
    void customUserDetailsServiceNormalizesRoleAndHandlesNullPassword() {
        User legacyUser = new User();
        legacyUser.setEmail("Legacy@Example.com");
        legacyUser.setPassword(null);
        legacyUser.setRole("user");

        when(userRepository.findByEmail("legacy@example.com")).thenReturn(null);
        when(userRepository.findAllByEmailIgnoreCase("legacy@example.com"))
                .thenReturn(Collections.singletonList(legacyUser));

        UserDetails details = customUserDetailsService.loadUserByUsername(" legacy@example.com ");
        assertEquals("Legacy@Example.com", details.getUsername());
        assertEquals("", details.getPassword());
        assertTrue(details.getAuthorities().stream()
                .anyMatch(a -> "ROLE_USER".equals(a.getAuthority())));
    }

    @Test
    void adminProductServiceNormalizesImageUrlsAndSortsNewestFirst() {
        AdminProductRequest req = new AdminProductRequest();
        req.setName("  4K Dome Camera  ");
        req.setDescription("  Weatherproof IP67 camera  ");
        req.setPrice(4999.0);
        req.setStock(15);
        req.setBrand(" Hikvision ");
        req.setCategory(" Cameras ");
        req.setImageUrl(" https://example.com/1.jpg , https://example.com/2.jpg , ");

        when(productRepository.save(any(Product.class))).thenAnswer(inv -> inv.getArgument(0));

        Product saved = adminProductService.createProduct(req);
        assertEquals("4K Dome Camera", saved.getName());
        assertEquals("Cameras", saved.getCategory());
        assertEquals("https://example.com/1.jpg,https://example.com/2.jpg", saved.getImageUrl());

        when(productRepository.findAll(any(Sort.class))).thenReturn(Collections.singletonList(saved));
        List<Product> userVisible = userProductService.getAllProducts();
        assertEquals(1, userVisible.size());
        verify(productRepository).findAll(Sort.by(Sort.Direction.DESC, "id"));
    }

    @Test
    void adminProductServiceRejectsInvalidImageUrlScheme() {
        AdminProductRequest req = new AdminProductRequest();
        req.setName("Camera");
        req.setDescription("Desc");
        req.setPrice(1000.0);
        req.setStock(5);
        req.setCategory("Cameras");
        req.setImageUrl("ftp://invalid.com/cam.png");

        assertThrows(IllegalArgumentException.class, () -> adminProductService.createProduct(req));
    }
}
