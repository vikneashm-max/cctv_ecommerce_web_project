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
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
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
    private UserRepository userRepository;

    @Mock
    private ProductRepository productRepository;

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
        passwordEncoder = new BCryptPasswordEncoder();
        tokenProvider = new JwtTokenProvider();
        // 32-byte base64 key for HS256
        ReflectionTestUtils.setField(tokenProvider, "jwtSecret", "MDEyMzQ1Njc4OWFiY2RlZjAxMjM0NTY3ODlhYmNkZWY=");
        ReflectionTestUtils.setField(tokenProvider, "jwtExpirationInMs", 86400000L);
        tokenProvider.init();

        ReflectionTestUtils.setField(authController, "passwordEncoder", passwordEncoder);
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
    void loginHandlesMixedCaseWhitespaceAndDuplicateCaseVariantUsersSafely() {
        User oauthDuplicate = new User();
        oauthDuplicate.setId(1L);
        oauthDuplicate.setEmail("admin@example.com");
        oauthDuplicate.setPassword(passwordEncoder.encode("random-oauth-uuid"));
        oauthDuplicate.setRole("USER");

        User realAdmin = new User();
        realAdmin.setId(2L);
        realAdmin.setEmail(" Admin@Example.com ");
        realAdmin.setPassword(passwordEncoder.encode("secret123"));
        realAdmin.setRole("ADMIN");
        realAdmin.setFullName("Admin User");

        when(userRepository.findAllMatchingEmail("admin@example.com"))
                .thenReturn(Arrays.asList(oauthDuplicate, realAdmin));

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
    void loginRejectsWrongPasswordAndUpgradesManualPlaintextUser() {
        User manualUser = new User();
        manualUser.setId(10L);
        manualUser.setEmail("seeded@example.com");
        manualUser.setPassword("plainpass123");
        manualUser.setRole("admin");

        when(userRepository.findAllMatchingEmail("seeded@example.com"))
                .thenReturn(Collections.singletonList(manualUser));
        when(userRepository.save(any(User.class))).thenAnswer(inv -> inv.getArgument(0));

        UserLoginRequest wrongReq = new UserLoginRequest();
        wrongReq.setEmail("seeded@example.com");
        wrongReq.setPassword("wrongpass");
        assertThrows(BadCredentialsException.class, () -> authController.loginUser(wrongReq));

        UserLoginRequest rightReq = new UserLoginRequest();
        rightReq.setEmail("seeded@example.com");
        rightReq.setPassword("plainpass123");
        ResponseEntity<?> res = authController.loginUser(rightReq);
        assertEquals(200, res.getStatusCode().value());
        assertTrue(manualUser.getPassword().startsWith("$2a$"));
        assertEquals("ROLE_ADMIN", manualUser.getRole());
    }

    @Test
    void registerNormalizesEmailAndGeneratesValidJwt() {
        when(userRepository.findAllMatchingEmail(any())).thenReturn(Collections.emptyList());
        when(userRepository.findByEmail(any())).thenReturn(null);
        when(userRepository.findAllByEmailIgnoreCase(any())).thenReturn(Collections.emptyList());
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
        legacyUser.setEmail(" Legacy@Example.com ");
        legacyUser.setPassword(null);
        legacyUser.setRole("user");

        when(userRepository.findAllMatchingEmail("legacy@example.com"))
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
