package com.slotwise.common.security;

import com.slotwise.booking.entity.Booking;
import com.slotwise.common.exception.InvalidBookingException;
import com.slotwise.common.exception.ResourceNotFoundException;
import com.slotwise.resource.entity.Resource;
import com.slotwise.user.entity.Role;
import com.slotwise.user.entity.User;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Component;

import java.util.Arrays;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

@Component("bookingPolicy")
public class BookingPolicyEvaluator {

    private static final String ROLE_ADMIN = "ADMIN";
    private static final String ROLE_FACULTY = "FACULTY";
    private static final String ROLE_STUDENT = "STUDENT";

    public boolean canViewResource(User user, Resource resource) {
        if (resource == null) {
            return false;
        }
        if (Boolean.TRUE.equals(resource.getActive())) {
            return true;
        }
        return hasRole(user, ROLE_ADMIN) || hasRole(user, ROLE_FACULTY);
    }

    public void assertCanCreateBooking(User user, Resource resource) {
        if (user == null || !"ACTIVE".equalsIgnoreCase(user.getAccountStatus())) {
            throw new AccessDeniedException("Account is not active");
        }
        if (resource == null || !Boolean.TRUE.equals(resource.getActive())) {
            throw new ResourceNotFoundException("Resource not found or inactive");
        }

        String allowedRolesRaw = resource.getAllowedRoles();
        if (allowedRolesRaw != null && !allowedRolesRaw.isBlank() && !hasRole(user, ROLE_ADMIN)) {
            Set<String> allowedRoles = Arrays.stream(allowedRolesRaw.split(","))
                    .map(String::trim)
                    .filter(s -> !s.isEmpty())
                    .map(this::normalizeRoleName)
                    .collect(Collectors.toSet());
            Set<String> userRoles = extractNormalizedRoles(user);
            boolean permitted = userRoles.stream().anyMatch(allowedRoles::contains);
            if (!permitted) {
                throw new AccessDeniedException("Your role is not permitted to book this resource");
            }
        }

        String resDept = resource.getDepartment();
        String userDept = user.getDepartment();
        boolean isStudentOnly = hasRole(user, ROLE_STUDENT)
                && !hasRole(user, ROLE_FACULTY)
                && !hasRole(user, ROLE_ADMIN);

        if (resDept != null && !resDept.isBlank() && !"General".equalsIgnoreCase(resDept.trim())
                && userDept != null && !userDept.isBlank()
                && isStudentOnly
                && !resDept.trim().equalsIgnoreCase(userDept.trim())) {
            throw new AccessDeniedException("Resource is restricted to the " + resource.getDepartment() + " department");
        }
    }

    public void assertCanCancelBooking(User user, Booking booking) {
        if (user == null || user.getId() == null || booking == null
                || booking.getUser() == null || booking.getUser().getId() == null
                || !booking.getUser().getId().equals(user.getId())) {
            throw new AccessDeniedException("You can only cancel your own bookings");
        }

        String status = booking.getStatus();
        if (!"REQUESTED".equals(status) && !"CONFIRMED".equals(status)) {
            throw new InvalidBookingException("Booking cannot be cancelled in its current state: " + status);
        }
    }

    public boolean canManageBooking(User user, Booking booking) {
        if (user == null || booking == null || booking.getResource() == null) {
            return false;
        }
        if (hasRole(user, ROLE_ADMIN)) {
            return true;
        }
        if (!hasRole(user, ROLE_FACULTY)) {
            return false;
        }

        Resource resource = booking.getResource();
        if (user.getCampus() != null
                && resource.getBuilding() != null
                && resource.getBuilding().getCampus() != null
                && !user.getCampus().getId().equals(resource.getBuilding().getCampus().getId())) {
            return false;
        }

        String resDept = resource.getDepartment();
        String userDept = user.getDepartment();

        if (userDept != null && !userDept.isBlank()) {
            return resDept == null
                    || resDept.isBlank()
                    || "General".equalsIgnoreCase(resDept.trim())
                    || resDept.trim().equalsIgnoreCase(userDept.trim());
        }

        String resourceType = resource.getResourceType();
        if (resourceType != null) {
            String normalizedType = resourceType.trim().toUpperCase(Locale.ROOT);
            if ("AUDITORIUM".equals(normalizedType) || "CONFERENCE_HALL".equals(normalizedType)) {
                return false;
            }
        }
        return true;
    }

    public void assertCanManageBooking(User user, Booking booking) {
        if (!canManageBooking(user, booking)) {
            throw new AccessDeniedException("You are not authorized to approve or reject bookings for this resource");
        }
    }

    private Set<String> extractNormalizedRoles(User user) {
        if (user == null || user.getRoles() == null) {
            return Set.of();
        }
        return user.getRoles().stream()
                .map(Role::getName)
                .filter(Objects::nonNull)
                .map(this::normalizeRoleName)
                .collect(Collectors.toSet());
    }

    private String normalizeRoleName(String roleName) {
        String normalized = roleName.trim().toUpperCase(Locale.ROOT);
        if (normalized.startsWith("ROLE_")) {
            normalized = normalized.substring("ROLE_".length());
        }
        return normalized;
    }

    private boolean hasRole(User user, String roleName) {
        return extractNormalizedRoles(user).contains(normalizeRoleName(roleName));
    }
}
