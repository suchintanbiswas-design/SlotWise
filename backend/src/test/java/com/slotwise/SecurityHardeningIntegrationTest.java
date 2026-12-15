package com.slotwise;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.slotwise.auth.dto.LoginRequest;
import com.slotwise.auth.dto.RefreshTokenRequest;
import com.slotwise.auth.dto.RegisterRequest;
import com.slotwise.booking.dto.BookingRequest;
import com.slotwise.booking.entity.Booking;
import com.slotwise.booking.repository.BookingRepository;
import com.slotwise.common.audit.AuditChainVerificationResult;
import com.slotwise.common.audit.AuditLog;
import com.slotwise.common.audit.AuditLogRepository;
import com.slotwise.common.audit.AuditLogService;
import com.slotwise.common.security.AuthRateLimitFilter;
import com.slotwise.resource.entity.Building;
import com.slotwise.resource.entity.Campus;
import com.slotwise.resource.entity.Resource;
import com.slotwise.resource.repository.BuildingRepository;
import com.slotwise.resource.repository.CampusRepository;
import com.slotwise.resource.repository.ResourceRepository;
import com.slotwise.user.entity.Role;
import com.slotwise.user.entity.User;
import com.slotwise.user.repository.RoleRepository;
import com.slotwise.user.repository.UserRepository;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import java.time.Instant;
import java.time.ZonedDateTime;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Import(TestcontainersConfiguration.class)
public class SecurityHardeningIntegrationTest {

    private static final String STRONG_PASSWORD = "StrongPassword!123";

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private AuthRateLimitFilter authRateLimitFilter;

    @Autowired
    private AuditLogService auditLogService;

    @Autowired
    private AuditLogRepository auditLogRepository;

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private RoleRepository roleRepository;

    @Autowired
    private CampusRepository campusRepository;

    @Autowired
    private BuildingRepository buildingRepository;

    @Autowired
    private ResourceRepository resourceRepository;

    @Autowired
    private BookingRepository bookingRepository;

    @Autowired
    private PasswordEncoder passwordEncoder;

    @BeforeEach
    void setUp() {
        authRateLimitFilter.reset();
    }

    @AfterEach
    void tearDown() {
        authRateLimitFilter.reset();
    }

    @Test
    void shouldRejectSqlInjectionPayloadsWithoutCompromisingQueries() throws Exception {
        String suffix = uniqueSuffix();
        String legitEmail = "sqli-legit-" + suffix + "@vit.ac.in";

        registerViaApi("Legit User " + suffix, legitEmail, STRONG_PASSWORD);
        long baselineUsers = userRepository.count();

        List<String> sqliPayloads = List.of(
                "' OR '1'='1' --",
                "admin@vit.ac.in' UNION SELECT 1--",
                "'; DROP TABLE users; --"
        );

        for (String payload : sqliPayloads) {
            MvcResult emailInjectionResult = mockMvc.perform(post("/api/v1/auth/login")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(new LoginRequest(payload, STRONG_PASSWORD))))
                    .andReturn();
            int emailStatus = emailInjectionResult.getResponse().getStatus();
            assertNotEquals(200, emailStatus, "SQLi email payload must never authenticate");
            assertNotEquals(500, emailStatus, "SQLi email payload must never trigger 500");
            assertTrue(emailStatus == 400 || emailStatus == 401, "Expected 400 or 401 for invalid email payload");

            mockMvc.perform(post("/api/v1/auth/login")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(new LoginRequest(legitEmail, payload))))
                    .andExpect(status().isUnauthorized());
        }

        String injectedNameEmail = "sqli-name-" + suffix + "@vit.ac.in";
        registerViaApi("'; DROP TABLE users; --", injectedNameEmail, STRONG_PASSWORD);

        assertEquals(baselineUsers + 1, userRepository.count());

        mockMvc.perform(post("/api/v1/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new LoginRequest(legitEmail, STRONG_PASSWORD))))
                .andExpect(status().isOk());
    }

    @Test
    void shouldSanitizeXssPayloadsAndEmitSecurityHeaders() throws Exception {
        String suffix = uniqueSuffix();
        String email = "xss-" + suffix + "@vit.ac.in";
        String rawName = "<script>alert('xss')</script>Alice Student";

        MvcResult regResult = mockMvc.perform(post("/api/v1/auth/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new RegisterRequest(rawName, email, STRONG_PASSWORD))))
                .andExpect(status().isOk())
                .andExpect(header().string("X-Content-Type-Options", "nosniff"))
                .andExpect(header().string("X-Frame-Options", "DENY"))
                .andExpect(header().string("Referrer-Policy", "strict-origin-when-cross-origin"))
                .andExpect(header().exists("Permissions-Policy"))
                .andExpect(header().exists("Content-Security-Policy"))
                .andReturn();

        JsonNode regJson = objectMapper.readTree(regResult.getResponse().getContentAsString());
        String returnedName = regJson.get("fullName").asText();
        String accessToken = regJson.get("token").asText();

        assertFalse(returnedName.contains("<"), "Sanitized fullName must not contain <");
        assertFalse(returnedName.contains(">"), "Sanitized fullName must not contain >");
        assertTrue(returnedName.contains("Alice Student"));

        User storedUser = userRepository.findByEmail(email).orElseThrow();
        assertFalse(storedUser.getFullName().contains("<"));
        assertFalse(storedUser.getFullName().contains(">"));
        assertTrue(storedUser.getFullName().contains("Alice Student"));

        Building building = createCampusAndBuilding("XSS-" + suffix);
        Resource resource = createResource("XSS Room " + suffix, "LAB", building, "General", null, false, true);

        ZonedDateTime startsAt = ZonedDateTime.now().plusDays(2).truncatedTo(ChronoUnit.SECONDS);
        ZonedDateTime endsAt = startsAt.plusHours(1);
        BookingRequest bookingRequest = new BookingRequest(
                resource.getId(),
                startsAt,
                endsAt,
                "<img src=x onerror=alert(1)>Project Review"
        );

        MvcResult bookingResult = mockMvc.perform(post("/api/v1/bookings")
                        .header("Authorization", "Bearer " + accessToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(bookingRequest)))
                .andExpect(status().isCreated())
                .andReturn();

        JsonNode bookingJson = objectMapper.readTree(bookingResult.getResponse().getContentAsString());
        String returnedPurpose = bookingJson.get("purpose").asText();
        assertFalse(returnedPurpose.contains("<"), "Sanitized purpose must not contain <");
        assertFalse(returnedPurpose.contains(">"), "Sanitized purpose must not contain >");
        assertTrue(returnedPurpose.contains("Project Review"));

        UUID bookingId = UUID.fromString(bookingJson.get("id").asText());
        Booking storedBooking = bookingRepository.findById(bookingId).orElseThrow();
        assertFalse(storedBooking.getPurpose().contains("<"));
        assertFalse(storedBooking.getPurpose().contains(">"));
        assertTrue(storedBooking.getPurpose().contains("Project Review"));
    }

    @Test
    void shouldEnforceIdorAndAbacPoliciesAcrossEndpoints() throws Exception {
        String suffix = uniqueSuffix();
        Building building = createCampusAndBuilding("ABAC-" + suffix);
        Campus campus = building.getCampus();

        Role studentRole = getOrCreateRole("STUDENT");
        Role facultyRole = getOrCreateRole("FACULTY");

        User studentA = createUserWithRole("abac-a-" + suffix + "@vit.ac.in", "Student A", "CSE", campus, studentRole);
        User studentB = createUserWithRole("abac-b-" + suffix + "@vit.ac.in", "Student B", "ECE", campus, studentRole);
        User studentMech = createUserWithRole("abac-m-" + suffix + "@vit.ac.in", "Student M", "MECH", campus, studentRole);
        User facultyCse = createUserWithRole("abac-fac-" + suffix + "@vit.ac.in", "Faculty CSE", "CSE", campus, facultyRole);

        Resource cseResource = createResource("CSE Lab " + suffix, "LAB", building, "CSE", null, true, true);
        Resource mechResource = createResource("MECH Lab " + suffix, "LAB", building, "MECH", null, true, true);
        Resource inactiveResource = createResource("Inactive Room " + suffix, "LAB", building, "General", null, false, false);

        String tokenA = loginAndExtractField(studentA.getEmail(), STRONG_PASSWORD, "token");
        String tokenB = loginAndExtractField(studentB.getEmail(), STRONG_PASSWORD, "token");
        String tokenMech = loginAndExtractField(studentMech.getEmail(), STRONG_PASSWORD, "token");
        String tokenFacultyCse = loginAndExtractField(facultyCse.getEmail(), STRONG_PASSWORD, "token");

        mockMvc.perform(get("/api/v1/resources/" + inactiveResource.getId())
                        .header("Authorization", "Bearer " + tokenA))
                .andExpect(status().isNotFound());

        ZonedDateTime start1 = ZonedDateTime.now().plusDays(3).truncatedTo(ChronoUnit.SECONDS);
        ZonedDateTime end1 = start1.plusHours(1);

        mockMvc.perform(post("/api/v1/bookings")
                        .header("Authorization", "Bearer " + tokenB)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new BookingRequest(cseResource.getId(), start1, end1, "Cross-dept"))))
                .andExpect(status().isForbidden());

        MvcResult cseBookingRes = mockMvc.perform(post("/api/v1/bookings")
                        .header("Authorization", "Bearer " + tokenA)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new BookingRequest(cseResource.getId(), start1, end1, "CSE Lab Session"))))
                .andExpect(status().isCreated())
                .andReturn();
        String cseBookingId = objectMapper.readTree(cseBookingRes.getResponse().getContentAsString()).get("id").asText();

        mockMvc.perform(post("/api/v1/bookings/" + cseBookingId + "/cancel")
                        .header("Authorization", "Bearer " + tokenB))
                .andExpect(status().isForbidden());

        mockMvc.perform(get("/api/v1/admin/bookings/pending")
                        .header("Authorization", "Bearer " + tokenA))
                .andExpect(status().isForbidden());

        ZonedDateTime start2 = ZonedDateTime.now().plusDays(4).truncatedTo(ChronoUnit.SECONDS);
        ZonedDateTime end2 = start2.plusHours(1);
        MvcResult mechBookingRes = mockMvc.perform(post("/api/v1/bookings")
                        .header("Authorization", "Bearer " + tokenMech)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new BookingRequest(mechResource.getId(), start2, end2, "MECH Workshop"))))
                .andExpect(status().isCreated())
                .andReturn();
        String mechBookingId = objectMapper.readTree(mechBookingRes.getResponse().getContentAsString()).get("id").asText();

        mockMvc.perform(post("/api/v1/admin/bookings/" + mechBookingId + "/approve")
                        .header("Authorization", "Bearer " + tokenFacultyCse))
                .andExpect(status().isForbidden());

        mockMvc.perform(post("/api/v1/admin/bookings/" + cseBookingId + "/approve")
                        .header("Authorization", "Bearer " + tokenFacultyCse))
                .andExpect(status().isOk());
    }

    @Test
    void shouldEnforceAccountLockoutAndRateLimitingAgainstBruteForce() throws Exception {
        String suffix = uniqueSuffix();
        String email = "lockout-" + suffix + "@vit.ac.in";

        registerViaApi("Lockout User", email, STRONG_PASSWORD);

        for (int i = 0; i < 5; i++) {
            mockMvc.perform(post("/api/v1/auth/login")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(new LoginRequest(email, "WrongPassword!99"))))
                    .andExpect(status().isUnauthorized());
        }

        mockMvc.perform(post("/api/v1/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new LoginRequest(email, STRONG_PASSWORD))))
                .andExpect(status().isLocked());

        authRateLimitFilter.reset();

        String rateLimitEmail = "ratelimit-probe-" + suffix + "@vit.ac.in";
        String clientIp = "198.51.100.42";
        for (int i = 0; i < 15; i++) {
            mockMvc.perform(post("/api/v1/auth/login")
                            .header("X-Forwarded-For", clientIp)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(new LoginRequest(rateLimitEmail, "WrongPassword!99"))))
                    .andExpect(status().isUnauthorized());
        }

        MvcResult rateLimited = mockMvc.perform(post("/api/v1/auth/login")
                        .header("X-Forwarded-For", clientIp)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new LoginRequest(rateLimitEmail, "WrongPassword!99"))))
                .andExpect(status().isTooManyRequests())
                .andReturn();

        String retryAfter = rateLimited.getResponse().getHeader("Retry-After");
        assertNotNull(retryAfter, "Retry-After header must be present on 429 response");
        assertFalse(retryAfter.isBlank(), "Retry-After header must not be blank");
    }

    @Test
    void shouldPreventTokenReplayLogoutReuseAndMalformedTokenErrors() throws Exception {
        String suffix = uniqueSuffix();
        String email = "replay-" + suffix + "@vit.ac.in";

        JsonNode initialAuth = registerViaApi("Replay User", email, STRONG_PASSWORD);
        String refreshToken1 = initialAuth.get("refreshToken").asText();

        MvcResult refreshRes = mockMvc.perform(post("/api/v1/auth/refresh")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new RefreshTokenRequest(refreshToken1))))
                .andExpect(status().isOk())
                .andReturn();
        JsonNode refreshedJson = objectMapper.readTree(refreshRes.getResponse().getContentAsString());
        String accessToken2 = refreshedJson.get("token").asText();
        String refreshToken2 = refreshedJson.get("refreshToken").asText();

        mockMvc.perform(post("/api/v1/auth/refresh")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new RefreshTokenRequest(refreshToken1))))
                .andExpect(status().isUnauthorized());

        mockMvc.perform(post("/api/v1/auth/refresh")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new RefreshTokenRequest(refreshToken2))))
                .andExpect(status().isUnauthorized());

        mockMvc.perform(get("/api/v1/resources")
                        .header("Authorization", "Bearer " + accessToken2))
                .andExpect(status().isUnauthorized());

        MvcResult loginAgain = mockMvc.perform(post("/api/v1/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new LoginRequest(email, STRONG_PASSWORD))))
                .andExpect(status().isOk())
                .andReturn();
        JsonNode loginAgainJson = objectMapper.readTree(loginAgain.getResponse().getContentAsString());
        String accessToken3 = loginAgainJson.get("token").asText();
        String refreshToken3 = loginAgainJson.get("refreshToken").asText();

        mockMvc.perform(post("/api/v1/auth/logout")
                        .header("Authorization", "Bearer " + accessToken3)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new RefreshTokenRequest(refreshToken3))))
                .andExpect(status().isNoContent());

        mockMvc.perform(get("/api/v1/resources")
                        .header("Authorization", "Bearer " + accessToken3))
                .andExpect(status().isUnauthorized());

        mockMvc.perform(post("/api/v1/auth/refresh")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new RefreshTokenRequest(refreshToken3))))
                .andExpect(status().isUnauthorized());

        mockMvc.perform(get("/api/v1/resources")
                        .header("Authorization", "Bearer malformed.jwt.token"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void shouldMaintainTamperEvidentAuditChainAndRedactSecrets() throws Exception {
        String suffix = uniqueSuffix();
        String email = "audit-" + suffix + "@vit.ac.in";

        JsonNode regJson = registerViaApi("Audit User", email, STRONG_PASSWORD);
        String jwt = regJson.get("token").asText();

        AuditLog probe = auditLogService.record(
                "SECURITY_PROBE",
                email,
                "STUDENT",
                "TEST",
                suffix,
                "SUCCESS",
                "Authorization: Bearer " + jwt + " password=" + STRONG_PASSWORD
        );
        assertNotNull(probe.getSequenceNum(), "Sequence number should be populated after insert");
        assertTrue(probe.getDetails().contains("[REDACTED]"), "Sensitive fields must be masked in audit details");

        AuditChainVerificationResult validResult = auditLogService.verifyChain();
        assertTrue(validResult.valid(), "Expected intact audit hash chain: " + validResult.message());
        assertTrue(validResult.entriesVerified() > 0, "Expected verified audit entries > 0");

        List<AuditLog> entries = auditLogRepository.findAllByOrderBySequenceNumAsc();
        for (AuditLog entry : entries) {
            String details = entry.getDetails();
            if (details != null) {
                assertFalse(details.contains(STRONG_PASSWORD), "Raw password leaked in audit details");
                assertFalse(details.contains("Bearer eyJ"), "Raw Bearer JWT leaked in audit details");
            }
        }

        AuditLog tampered = new AuditLog();
        tampered.setOccurredAt(Instant.now().truncatedTo(ChronoUnit.MILLIS));
        tampered.setEventType("TAMPER_CHECK");
        tampered.setOutcome("DENIED");
        tampered.setPrevHash("tampered-" + UUID.randomUUID());
        tampered.setEntryHash("tampered-hash-" + UUID.randomUUID());
        AuditLog savedTampered = auditLogRepository.saveAndFlush(tampered);

        try {
            AuditChainVerificationResult invalidResult = auditLogService.verifyChain();
            assertFalse(invalidResult.valid(), "Expected tamper detection to fail chain verification");
            assertNotNull(invalidResult.brokenAtSequence());
        } finally {
            auditLogRepository.deleteById(savedTampered.getId());
            auditLogRepository.flush();
        }

        assertTrue(auditLogService.verifyChain().valid(), "Audit chain should be valid again after cleanup");
    }

    private JsonNode registerViaApi(String fullName, String email, String password) throws Exception {
        MvcResult result = mockMvc.perform(post("/api/v1/auth/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new RegisterRequest(fullName, email, password))))
                .andExpect(status().isOk())
                .andReturn();
        return objectMapper.readTree(result.getResponse().getContentAsString());
    }

    private String loginAndExtractField(String email, String password, String fieldName) throws Exception {
        MvcResult result = mockMvc.perform(post("/api/v1/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new LoginRequest(email, password))))
                .andExpect(status().isOk())
                .andReturn();
        return objectMapper.readTree(result.getResponse().getContentAsString()).get(fieldName).asText();
    }

    private Role getOrCreateRole(String roleName) {
        return roleRepository.findByName(roleName)
                .orElseGet(() -> {
                    Role role = new Role();
                    role.setName(roleName);
                    return roleRepository.saveAndFlush(role);
                });
    }

    private User createUserWithRole(String email, String fullName, String department, Campus campus, Role role) {
        User user = new User();
        user.setEmail(email);
        user.setFullName(fullName);
        user.setPasswordHash(passwordEncoder.encode(STRONG_PASSWORD));
        user.setAccountStatus("ACTIVE");
        user.setFailedLoginAttempts(0);
        user.setTokenVersion(0);
        user.setDepartment(department);
        user.setCampus(campus);
        user.setRoles(Set.of(role));
        return userRepository.saveAndFlush(user);
    }

    private Building createCampusAndBuilding(String tag) {
        Campus campus = new Campus();
        campus.setName("Campus-" + tag);
        campus.setTimezone("UTC");
        campus = campusRepository.saveAndFlush(campus);

        Building building = new Building();
        building.setName("Building-" + tag);
        building.setCampus(campus);
        return buildingRepository.saveAndFlush(building);
    }

    private Resource createResource(
            String name,
            String resourceType,
            Building building,
            String department,
            String allowedRoles,
            boolean approvalRequired,
            boolean active) {
        Resource resource = new Resource();
        resource.setName(name);
        resource.setResourceType(resourceType);
        resource.setCapacity(30);
        resource.setBuilding(building);
        resource.setDepartment(department);
        resource.setAllowedRoles(allowedRoles);
        resource.setApprovalRequired(approvalRequired);
        resource.setActive(active);
        return resourceRepository.saveAndFlush(resource);
    }

    private String uniqueSuffix() {
        return UUID.randomUUID().toString().substring(0, 8);
    }
}
