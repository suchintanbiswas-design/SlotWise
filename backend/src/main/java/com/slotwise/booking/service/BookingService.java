package com.slotwise.booking.service;

import com.slotwise.booking.dto.BookingRequest;
import com.slotwise.booking.dto.BookingResponse;
import com.slotwise.booking.entity.Booking;
import com.slotwise.booking.repository.BookingRepository;
import com.slotwise.common.audit.AuditLogService;
import com.slotwise.common.exception.InvalidBookingException;
import com.slotwise.common.exception.ResourceNotFoundException;
import com.slotwise.common.exception.ResourceUnavailableException;
import com.slotwise.common.security.BookingPolicyEvaluator;
import com.slotwise.common.security.InputSanitizer;
import com.slotwise.resource.entity.Resource;
import com.slotwise.resource.repository.ResourceRepository;
import com.slotwise.user.entity.User;
import com.slotwise.user.repository.UserRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.ConcurrencyFailureException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.security.core.userdetails.UsernameNotFoundException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Duration;
import java.util.List;
import java.util.UUID;
import java.util.stream.Collectors;

@Service
@RequiredArgsConstructor
public class BookingService {

    private final BookingRepository bookingRepository;
    private final ResourceRepository resourceRepository;
    private final UserRepository userRepository;
    private final BookingPolicyEvaluator bookingPolicy;
    private final InputSanitizer inputSanitizer;
    private final AuditLogService auditLogService;

    @Transactional
    public BookingResponse createBooking(BookingRequest request, String userEmail) {
        if (!request.startsAt().isBefore(request.endsAt())) {
            throw new InvalidBookingException("Start time must be strictly before end time.");
        }

        User user = userRepository.findByEmail(userEmail)
                .orElseThrow(() -> new UsernameNotFoundException("User not found."));

        Resource resource = resourceRepository.findByIdForUpdate(request.resourceId())
                .orElseThrow(() -> new ResourceNotFoundException("Resource not found with ID: " + request.resourceId()));

        bookingPolicy.assertCanCreateBooking(user, resource);

        Duration duration = Duration.between(request.startsAt(), request.endsAt());
        if (resource.getMinDurationMinutes() != null
                && duration.compareTo(Duration.ofMinutes(resource.getMinDurationMinutes())) < 0) {
            throw new InvalidBookingException("Booking duration must be at least " + resource.getMinDurationMinutes() + " minutes.");
        }
        if (resource.getMaxDurationMinutes() != null
                && duration.compareTo(Duration.ofMinutes(resource.getMaxDurationMinutes())) > 0) {
            throw new InvalidBookingException("Booking duration must not exceed " + resource.getMaxDurationMinutes() + " minutes.");
        }

        Booking booking = new Booking();
        booking.setUser(user);
        booking.setResource(resource);
        booking.setStartsAt(request.startsAt());
        booking.setEndsAt(request.endsAt());
        booking.setPurpose(inputSanitizer.sanitizePlainText(request.purpose()));

        // Auto-confirm if no approval is required, otherwise set to REQUESTED
        booking.setStatus(resource.getApprovalRequired() ? "REQUESTED" : "CONFIRMED");

        try {
            // MUST use saveAndFlush to force the immediate execution of the SQL INSERT.
            // If we only use save(), Hibernate delays execution until commit, bypassing this try-catch block.
            Booking savedBooking = bookingRepository.saveAndFlush(booking);
            auditLogService.record(
                    "BOOKING_CREATED",
                    user,
                    "BOOKING",
                    savedBooking.getId().toString(),
                    "SUCCESS",
                    "resourceId=" + resource.getId() + ", status=" + savedBooking.getStatus()
            );
            return mapToResponse(savedBooking);
        } catch (DataIntegrityViolationException | ConcurrencyFailureException e) {
            // Handles both the exclusion-constraint violation and a deadlock/lock failure under heavy concurrency
            auditLogService.record(
                    "BOOKING_CONFLICT",
                    user,
                    "RESOURCE",
                    resource.getId().toString(),
                    "DENIED",
                    "Overlapping booking conflict on resourceId=" + resource.getId()
            );
            throw new ResourceUnavailableException("The resource is already booked for the selected time slot.");
        }
    }

    @Transactional(readOnly = true)
    public List<BookingResponse> getUserBookings(String userEmail) {
        User user = userRepository.findByEmail(userEmail)
                .orElseThrow(() -> new UsernameNotFoundException("User not found."));

        return bookingRepository.findByUserId(user.getId()).stream()
                .map(this::mapToResponse)
                .collect(Collectors.toList());
    }

    @Transactional
    public BookingResponse cancelBooking(UUID bookingId, String userEmail) {
        Booking booking = bookingRepository.findById(bookingId)
                .orElseThrow(() -> new ResourceNotFoundException("Booking not found with ID: " + bookingId));

        User user = userRepository.findByEmail(userEmail)
                .orElseThrow(() -> new UsernameNotFoundException("User not found."));

        bookingPolicy.assertCanCancelBooking(user, booking);

        booking.setStatus("CANCELLED");
        auditLogService.record(
                "BOOKING_CANCELLED",
                user,
                "BOOKING",
                booking.getId().toString(),
                "SUCCESS",
                "resourceId=" + booking.getResource().getId()
        );
        // No need for saveAndFlush here since a status update to CANCELLED
        // will safely drop it from the PostgreSQL exclusion constraint view.
        return mapToResponse(booking);
    }

    @Transactional(readOnly = true)
    public List<BookingResponse> getPendingBookings() {
        return bookingRepository.findByStatusOrderByStartsAtAsc("REQUESTED").stream()
                .map(this::mapToResponse)
                .collect(Collectors.toList());
    }

    @Transactional(readOnly = true)
    public List<BookingResponse> getPendingBookings(String adminEmail) {
        User currentUser = userRepository.findByEmail(adminEmail)
                .orElseThrow(() -> new UsernameNotFoundException("User not found."));

        return bookingRepository.findByStatusOrderByStartsAtAsc("REQUESTED").stream()
                .filter(booking -> bookingPolicy.canManageBooking(currentUser, booking))
                .map(this::mapToResponse)
                .collect(Collectors.toList());
    }

    @Transactional
    public BookingResponse approveBooking(UUID bookingId, String adminEmail) {
        Booking booking = bookingRepository.findById(bookingId)
                .orElseThrow(() -> new ResourceNotFoundException("Booking not found with ID: " + bookingId));

        User admin = userRepository.findByEmail(adminEmail)
                .orElseThrow(() -> new UsernameNotFoundException("Admin user not found."));

        if (!"REQUESTED".equals(booking.getStatus())) {
            throw new InvalidBookingException("Only REQUESTED bookings can be approved.");
        }

        bookingPolicy.assertCanManageBooking(admin, booking);

        booking.setStatus("CONFIRMED");
        booking.setApprovedBy(admin);
        booking.setDecidedAt(java.time.ZonedDateTime.now());

        // No saveAndFlush needed for double-booking here; REQUESTED already holds the GiST slot.
        Booking saved = bookingRepository.save(booking);
        auditLogService.record(
                "BOOKING_APPROVED",
                admin,
                "BOOKING",
                saved.getId().toString(),
                "SUCCESS",
                "resourceId=" + saved.getResource().getId()
        );
        return mapToResponse(saved);
    }

    @Transactional
    public BookingResponse rejectBooking(UUID bookingId, String adminEmail) {
        Booking booking = bookingRepository.findById(bookingId)
                .orElseThrow(() -> new ResourceNotFoundException("Booking not found with ID: " + bookingId));

        User admin = userRepository.findByEmail(adminEmail)
                .orElseThrow(() -> new UsernameNotFoundException("Admin user not found."));

        if (!"REQUESTED".equals(booking.getStatus())) {
            throw new InvalidBookingException("Only REQUESTED bookings can be rejected.");
        }

        bookingPolicy.assertCanManageBooking(admin, booking);

        booking.setStatus("REJECTED");
        booking.setApprovedBy(admin);
        booking.setDecidedAt(java.time.ZonedDateTime.now());

        // Rejecting releases the slot, allowing others to book it.
        Booking saved = bookingRepository.save(booking);
        auditLogService.record(
                "BOOKING_REJECTED",
                admin,
                "BOOKING",
                saved.getId().toString(),
                "SUCCESS",
                "resourceId=" + saved.getResource().getId()
        );
        return mapToResponse(saved);
    }

    private BookingResponse mapToResponse(Booking booking) {
        return new BookingResponse(
                booking.getId(),
                booking.getResource().getId(),
                booking.getResource().getName(),
                booking.getUser().getId(),
                booking.getUser().getFullName(),
                booking.getStartsAt(),
                booking.getEndsAt(),
                booking.getStatus(),
                booking.getPurpose()
        );
    }
}
