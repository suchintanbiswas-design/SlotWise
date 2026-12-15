# SlotWise Threat Model (STRIDE)

**Document Classification:** Security Architecture Specification  
**Scope:** SlotWise Campus Resource Booking Platform (Frontend SPA, Nginx Edge Proxy/Static Server, Spring Boot Modular Monolith API, PostgreSQL 16 Database, Docker & CI Pipeline)  

---

## 1. System Architecture & Data Flows

### 1.1 Component Architecture

SlotWise is structured as a containerized full-stack web application composed of four primary runtime components:

| Component | Technology & Runtime | Port Mapping | Responsibilities |
|---|---|---|---|
| **Browser SPA** | React 19, TypeScript, Vite, TanStack Query, Axios (`axiosConfig.ts`) | Client-side (`http://localhost:5173`) | Renders UI routes (`/login`, `/register`, `/dashboard`, `/resources`, `/bookings`, `/admin/dashboard`), attaches Bearer JWTs from `localStorage`, and invalidates local session state on HTTP `401`. |
| **Nginx Static Server** | `nginx:alpine` (`frontend/Dockerfile`, `frontend/nginx.conf`) | Host `:5173` → Container `:80` | Serves compiled SPA static assets (`/usr/share/nginx/html`) with history-API fallback (`try_files $uri $uri/ /index.html`) and enforces HTTP response security headers / CSP at the web edge. |
| **Spring Boot Modular Monolith** | Java 21, Spring Boot 3.4.1, Spring Security 6, Spring Data JPA, JJWT 0.12.3 | `:8080` | Exposes `/api/v1/**` REST endpoints across six internal domain modules:<br>• **`auth`**: Registration, login, token refresh, logout, BCrypt verification (`AuthController`, `AuthService`).<br>• **`resource`**: Active resource catalog and detail lookup (`ResourceController`, `ResourceService`, `ResourceRepository`, `Campus`, `Building`, `Resource`).<br>• **`booking`**: Booking lifecycle, `PESSIMISTIC_WRITE` resource locking, ABAC policy evaluation (`BookingController`, `BookingService`, `BookingPolicyEvaluator`, `BookingRepository`, `Booking`).<br>• **`admin`**: Pending queue and approval/rejection workflows (`AdminBookingController`).<br>• **`user`**: User identities, roles, campus/department attributes (`User`, `Role`, `UserRepository`, `RoleRepository`).<br>• **`common`**: Security chain (`SecurityConfig`), JWT filter/signing (`JwtService`, `JwtAuthenticationFilter`), refresh token store (`RefreshTokenService`), hash-chained audit logging (`AuditLogService`), rate limiting, and sanitized error handling (`GlobalExceptionHandler`). |
| **PostgreSQL 16 Database** | `postgres:16`, Flyway migrations, `btree_gist` extension | Internal `:5432` (Host `:5433` in Compose) | Stores normalized relational state (`campuses`, `buildings`, `resources`, `users`, `roles`, `user_roles`, `bookings`, `refresh_tokens`, `audit_logs`) and enforces reservation exclusivity via `EXCLUDE USING gist` (`no_overlapping_active_bookings`) and `CHECK (starts_at < ends_at)`. |

```mermaid
flowchart TB
    subgraph ExtNet["TB1: Untrusted External Network"]
        Browser["Browser SPA (React 19 + Axios)<br/>TB2: localStorage <-> JS Execution Context"]
    end

    subgraph AppNet["Application & API Tier"]
        Nginx["Nginx Static Server (:5173 -> :80)<br/>SPA Bundle & Security Headers / CSP"]
        subgraph SpringAPI["Spring Boot 3.4.1 Modular Monolith (:8080)<br/>TB3: /api/v1/auth/** <-> /api/v1/**<br/>TB4: STUDENT <-> FACULTY (Dept) <-> ADMIN"]
            AuthMod["auth & common.security<br/>AuthController / JwtAuthenticationFilter / RefreshTokenService"]
            CoreMod["resource, booking & user<br/>BookingPolicyEvaluator / BookingService (PESSIMISTIC_WRITE)"]
            AdminMod["admin & audit<br/>AdminBookingController (@PreAuthorize) / AuditLogService"]
        end
    end

    subgraph DataTier["TB5: Data Tier"]
        PG[("PostgreSQL 16 (:5432 / :5433)<br/>slotwise_app role | Flyway | btree_gist")]
    end

    Browser -->|"HTTPS/HTTP Static Assets"| Nginx
    Browser -->|"DF1 / DF2: /api/v1/auth/*"| AuthMod
    Browser -->|"DF3 / DF4: Bearer JWT /api/v1/resources, bookings"| CoreMod
    Browser -->|"DF5: FACULTY/ADMIN Bearer JWT /api/v1/admin/*"| AdminMod
    AuthMod -->|"SQL over TCP"| PG
    CoreMod -->|"SELECT FOR UPDATE + INSERT + GiST Check"| PG
    AdminMod -->|"UPDATE Status + Hash-Chained Audit INSERT"| PG
```

### 1.2 Primary Data Flows

- **DF1 — Registration & Login:**  
  `Browser SPA` → `POST /api/v1/auth/register` or `POST /api/v1/auth/login` → `AuthService` (rate limit / lockout check, `BCryptPasswordEncoder` hashing/verification, server-enforced `STUDENT` role on registration) → `PostgreSQL` (`users`, `roles`, `refresh_tokens`) → returns short-lived Bearer JWT + rotating refresh token.
- **DF2 — Token Refresh & Logout:**  
  `Browser SPA` → `POST /api/v1/auth/refresh` or `POST /api/v1/auth/logout` → `RefreshTokenService` (SHA-256 hashed refresh token lookup, single-use rotation with reuse detection, or explicit revocation) → `PostgreSQL` (`refresh_tokens`, `audit_logs`).
- **DF3 — Resource Discovery:**  
  `Browser SPA` (Bearer JWT in `Authorization` header) → `JwtAuthenticationFilter` (signature, expiration, and active-user verification) → `GET /api/v1/resources` or `GET /api/v1/resources/{id}` (`ResourceController` / `ResourceService`) → `PostgreSQL` (`resources`, `buildings`, `campuses`).
- **DF4 — Booking Creation & Cancellation:**  
  `Browser SPA` (Bearer JWT) → `BookingController` → `BookingPolicyEvaluator` (ownership, active resource, duration/increment rules, department/campus eligibility) → `BookingService` (`findByIdForUpdate` acquiring `PESSIMISTIC_WRITE` row lock, `saveAndFlush` triggering PostgreSQL `no_overlapping_active_bookings` GiST exclusion check, or ownership/state checks on cancel) → `PostgreSQL` (`bookings`) → `AuditLogService` (`audit_logs`).
- **DF5 — Approval / Rejection & Audit Verification:**  
  `Browser SPA` (`FACULTY`/`ADMIN` Bearer JWT) → `AdminBookingController` (`@PreAuthorize("hasAnyRole('ADMIN', 'FACULTY')")` + ABAC department/campus scoping via `BookingPolicyEvaluator`) → `BookingService` (`REQUESTED` → `CONFIRMED` or `REJECTED` state transition) → `PostgreSQL` (`bookings`) → `AuditLogService` (append-only SHA-256 hash-chained `audit_logs` + chain integrity verification).

---

## 2. Protected Assets

| Asset ID | Asset Description | Repository / Runtime Store | Security Objective |
|---|---|---|---|
| **A1** | User credentials (`password_hash`) and `JWT_SECRET` signing key | `users.password_hash` in PostgreSQL; `JWT_SECRET` runtime secret / Spring configuration (`application.yml`) | **Confidentiality & Integrity** — prevent offline cracking of passwords and forgery of authentication tokens. |
| **A2** | Session credentials (short-lived JWT access tokens and single-use refresh tokens) | Browser `localStorage` (`jwt`, refresh token), HTTP `Authorization` headers, `refresh_tokens` table (SHA-256 hashes) | **Confidentiality & Integrity** — prevent session hijacking, replay, and unauthorized token extension. |
| **A3** | Booking integrity and exclusive room/lab time-slot allocation | `bookings` table, `no_overlapping_active_bookings` GiST constraint, `valid_time_range` check, `ResourceRepository.findByIdForUpdate` | **Integrity & Availability** — guarantee no overlapping `REQUESTED` or `CONFIRMED` bookings for the same resource under concurrent load. |
| **A4** | Campus resource catalog and availability state | `resources` table (`active`, `approval_required`, `min_duration_minutes`, `max_duration_minutes`, `booking_increment_minutes`), `buildings`, `campuses` | **Integrity** — ensure inactive or approval-gated spaces cannot be bypassed or misbooked. |
| **A5** | Role and attribute privilege boundaries | `roles` (`STUDENT`, `FACULTY`, `ADMIN`), `user_roles`, and user/resource ABAC attributes (`department`, `campus_id`) | **Integrity (Authorization)** — enforce strict separation between student requesters, department-scoped faculty approvers, and global admins. |
| **A6** | Tamper-evident security audit log chain | `audit_logs` table (`prev_hash` → `entry_hash` SHA-256 chain) | **Integrity & Non-Repudiation** — preserve an immutable, verifiable trail of authentication, booking, and administrative decisions. |

---

## 3. Trust Boundaries

| Boundary ID | Boundary Crossing | Crossing Parties & Validation Responsibility |
|---|---|---|
| **TB1** | **Untrusted External Network ↔ Nginx (`:5173`) and Spring Boot API (`:8080`)** | Public/campus client traffic enters Edge HTTP/TLS termination (`Nginx` serving SPA assets and `Spring Boot` handling `/api/v1/**`). Requires rate limiting, strict CORS, HTTP security headers, CSP, and TLS in production. |
| **TB2** | **Browser `localStorage` ↔ React SPA Execution Context (XSS Boundary)** | Any JavaScript running in the origin can read `localStorage` tokens (`jwt`). Relies on React JSX escaping, strict `Content-Security-Policy` disabling inline/remote script injection, and server-side input sanitization. |
| **TB3** | **Public Auth Routes (`/api/v1/auth/**`) ↔ Authenticated API Routes (`/api/v1/**`)** | Separates unauthenticated `permitAll()` endpoints (`register`, `login`, `refresh`, `logout`, `/error`) from `JwtAuthenticationFilter`-protected endpoints requiring valid signed access tokens and active user records. |
| **TB4** | **`STUDENT` Privilege Zone ↔ Department-Scoped `FACULTY` and Global `ADMIN` Privilege Zones** | Enforced via `@PreAuthorize` RBAC annotations on `AdminBookingController` and attribute-based access control (`BookingPolicyEvaluator`) scoping `FACULTY` approvals to matching department/campus boundaries while granting `ADMIN` global visibility. |
| **TB5** | **Spring Boot Application Runtime (`slotwise_app` least-privilege DB role) ↔ PostgreSQL Database (`:5432`)** | Separates the application persistence layer from the PostgreSQL engine and schema DDL privileges. Flyway migrations hold schema-owner rights during deployment, while runtime queries execute under `slotwise_app` without `DROP`, `TRUNCATE`, or `ALTER` rights, backed by parameterized JPA/JPQL and GiST constraints. |

---

## 4. STRIDE Threat Analysis & Countermeasures

| Threat ID | Category | Affected Asset & Boundary | Attack Scenario | Existing Control | Added Countermeasure |
|---|---|---|---|---|---|
| **S1** | **Spoofing** | **A1, A2**<br/>TB1, TB3 | Attacker performs automated credential stuffing or brute-force password guessing against `POST /api/v1/auth/login` to hijack student, faculty, or admin accounts. | `BCryptPasswordEncoder` (default cost 10) verifies password hashes in `AuthService.login`; `SecurityUser.isEnabled()` checks `account_status = 'ACTIVE'`. | Sliding-window rate limiting on auth endpoints + temporary account lockout after repeated failures + BCrypt cost factor **12** + uniform `401 Unauthorized` responses (avoiding user enumeration). |
| **S2** | **Spoofing** | **A2**<br/>TB1, TB2, TB3 | Attacker obtains a bearer JWT (e.g., via shared workstation, memory dump, or network capture) and replays it across its 24-hour validity window even after the user signs out. | Stateless HS256 JWT validation with `expiration: 86400000` (24h) in `application.yml`; client deletes `localStorage` entries on logout or `401`. | Reduce access-token TTL to **15 minutes** + issue rotating single-use **SHA-256 hashed refresh tokens** stored server-side with reuse detection (revoking token family on replay) + server-side `POST /api/v1/auth/logout` revocation. |
| **S3** | **Spoofing** | **A1, A2**<br/>TB1, TB3 | Attacker signs forged JWTs using the static repository secret committed in `application.yml`, or sends malformed/expired tokens to trigger unhandled `JwtException` 500 errors in `JwtAuthenticationFilter`. | `JwtService` verifies HS256 signatures against `application.security.jwt.secret-key`; `JwtAuthenticationFilter` catches `UsernameNotFoundException`. | Externalize a high-entropy **256-bit+ `JWT_SECRET`** injected strictly from environment/secrets (removing static production secrets), enforce HS256 verification, and handle `JwtException` cleanly in `JwtAuthenticationFilter` to return `401` without crashing the filter chain. |
| **T1** | **Tampering** | **A3**<br/>TB3, TB5 | Multiple concurrent users or automated scripts burst `POST /api/v1/bookings` for the same room and overlapping timestamps to create double bookings or trigger unhandled SQL deadlock errors (`40P01`). | `ResourceRepository.findByIdForUpdate` acquires a `PESSIMISTIC_WRITE` row lock inside `@Transactional`; `BookingService.createBooking` uses `saveAndFlush` catching `DataIntegrityViolationException \| ConcurrencyFailureException`; PostgreSQL enforces `EXCLUDE USING gist` (`no_overlapping_active_bookings`) and `CHECK (starts_at < ends_at)`. | Preserve the existing defense-in-depth (`PESSIMISTIC_WRITE` lock + GiST exclusion constraint + `CHECK`) and augment with server-side validation of `minDurationMinutes`, `maxDurationMinutes`, and `bookingIncrementMinutes`. |
| **T2** | **Tampering** | **A3, A4, A5**<br/>TB3, TB4 | Authenticated attacker modifies UUID path variables on `/api/v1/bookings/{id}/cancel`, `/api/v1/resources/{id}`, or `/api/v1/admin/bookings/{id}/approve\|reject` (IDOR) to cancel another user's reservation, book deactivated resources, or re-open terminal bookings. | `BookingService.cancelBooking` verifies `booking.getUser().getEmail().equals(userEmail)` and blocks cancelling `CANCELLED`/`COMPLETED` states; `AdminBookingController` enforces `@PreAuthorize` and `REQUESTED`-only state checks. | Enforce immutable owner ID checks across all booking reads/mutations, reject lookup/booking of `active = false` resources in `getResourceById`, lock down state machine transitions (blocking cancel on `REJECTED`/`PAST` bookings), and enforce `BookingPolicyEvaluator` ABAC checks. |
| **T3** | **Tampering** | **A1, A3, A4, A6**<br/>TB1, TB5 | Attacker injects SQL payloads into request parameters, JSON bodies, or UUID path parameters to extract or alter database records. | All repositories (`ResourceRepository`, `BookingRepository`, `UserRepository`, `RoleRepository`) use Spring Data derived queries or parameterized JPQL (`@Param("id")`) with Hibernate/PostgreSQL prepared statements and Jakarta Bean Validation (`@Valid`, `@Email`, `@NotNull`). | Enforce strict Jakarta Bean Validation + input format/length constraints (`@Size`, pattern checks) across all DTOs and add server-side sanitization of free-text fields (`fullName`, `purpose`) to strip dangerous HTML/control characters before persistence. |
| **T4** | **Tampering** | **A6**<br/>TB4, TB5 | Privileged attacker or compromised application session deletes, truncates, or alters rows in `audit_logs` to conceal unauthorized bookings or approvals. | None implemented (no dedicated audit log table exists; runtime DB connections use the `slotwise` schema-owner account). | Implement **SHA-256 hash-chained `audit_logs`** (`prev_hash` → `entry_hash`) + admin-only chain verification endpoint + least-privilege **`slotwise_app`** PostgreSQL runtime role granted `SELECT`/`INSERT`/`UPDATE`/`DELETE` only as needed, with **no `DROP`, `TRUNCATE`, or `ALTER`** privileges (and append-only rights on `audit_logs`). |
| **R1** | **Repudiation** | **A3, A5, A6**<br/>TB3, TB4 | A user or approver denies performing a failed login attempt, triggering a lockout, cancelling a confirmed room slot, or approving/rejecting a contested facility request. | `bookings` records only `approved_by`, `decided_at`, and `created_at` for approvals; `JwtAuthenticationFilter` logs a single Slf4j warning on unknown token users. | Record all security-relevant events (login success/failure, lockout, token refresh/reuse/logout, booking create/cancel, approve/reject) in immutable hash-chained `audit_logs` capturing actor ID, role, action, target ID, outcome, client IP, and UTC timestamp. |
| **I1** | **Information Disclosure** | **A2**<br/>TB2 | Stored or reflected XSS payload stored in user-supplied fields (`purpose`, `fullName`) or injected via third-party script executes in the browser and exfiltrates `jwt` / refresh tokens from `localStorage`. | React JSX auto-escapes rendered text content by default; no explicit `Content-Security-Policy` header is configured in Nginx or Spring Security. | Configure strict **`Content-Security-Policy`** (`default-src 'self'; script-src 'self'; object-src 'none'; frame-ancestors 'none'`) in `nginx.conf` / backend headers, preserve React JSX escaping (no `dangerouslySetInnerHTML`), and sanitize HTML/control characters server-side on input. |
| **I2** | **Information Disclosure** | **A1, A2**<br/>TB1, TB3 | Unhandled exceptions (`IllegalArgumentException`, `BadCredentialsException`, `JwtException`) or verbose application logs leak stack traces, SQL states, internal class names, or user credentials/tokens. | `application.yml` sets `spring.jpa.show-sql: false`; `GlobalExceptionHandler` normalizes 4 domain/validation exceptions into `{timestamp, status, error}`. | Enforce structured log redaction (never log raw passwords, JWTs, or refresh tokens) and expand `GlobalExceptionHandler` with safe, sanitized error payloads for auth, malformed JSON, JWT, and fallback `500` exceptions without stack traces. |
| **I3** | **Information Disclosure** | **A2, A4**<br/>TB1 | Attacker embeds SlotWise in an attacker-controlled `<iframe>` (clickjacking), exploits MIME-type sniffing, steals query/URL context via `Referer`, calls the API from untrusted origins, or fingerprints Nginx version headers. | `SecurityConfig` limits CORS `allowedOrigins` to `http://localhost:5173`; Spring Security 6 provides default cache/frame/content-type headers on API responses while `nginx.conf` sets none on static SPA responses. | Configure `X-Frame-Options: DENY`, `X-Content-Type-Options: nosniff`, `Referrer-Policy: strict-origin-when-cross-origin`, and `Strict-Transport-Security` on both Nginx and Spring Security; externalize/tighten CORS allowed origins per environment; disable Nginx version banner via `server_tokens off`. |
| **D1** | **Denial of Service** | **A3, A4**<br/>TB1, TB3 | Attacker floods `/api/v1/auth/*` with expensive BCrypt login/register requests (CPU exhaustion), submits multi-megabyte `purpose` strings, or books multi-year time windows to lock out a room indefinitely. | `PESSIMISTIC_WRITE` + `saveAndFlush` fails fast on slot conflicts; PostgreSQL enforces `starts_at < ends_at`. | Apply sliding-window rate limiting returning `429 Too Many Requests` on auth/API bursts, add `@Size` upper bounds on DTO string fields (`fullName`, `email`, `purpose`), and strictly enforce `Resource.minDurationMinutes` / `maxDurationMinutes` / `bookingIncrementMinutes` in `BookingService`. |
| **E1** | **Elevation of Privilege** | **A5**<br/>TB3, TB4 | A `STUDENT` invokes `/api/v1/admin/bookings/**` directly, self-assigns `ADMIN`/`FACULTY` during registration, or a compromised `FACULTY` account approves/rejects bookings belonging to another academic department or campus. | `@EnableMethodSecurity` and `@PreAuthorize("hasAnyRole('ADMIN', 'FACULTY')")` guard `AdminBookingController`; `AuthService.register` ignores client role input and assigns `"STUDENT"`. | Combine RBAC (`@PreAuthorize`) with ABAC `BookingPolicyEvaluator` enforcing department and `campus_id` scoping for `FACULTY` approvers (with global scope restricted to `ADMIN`), while keeping server-enforced `STUDENT` role assignment on self-registration. |

---

## 5. Residual Risks & Operational Assumptions

1. **Production TLS Termination & Transport Security:**  
   Local container orchestration in `docker-compose.yml` exposes plain HTTP on `:5173` (Nginx) and `:8080` (Spring Boot) and binds PostgreSQL on `:5433`. In any non-local deployment, a reverse proxy or ingress load balancer **must** terminate TLS 1.2/1.3 over HTTPS, disable external exposure of `:5432`/`:5433`, and enable `Strict-Transport-Security` (`HSTS`) so Bearer tokens, credentials, and refresh tokens are never transmitted in cleartext.

2. **`localStorage` Token Storage Trade-Off:**  
   Because the React 19 SPA stores session tokens in `localStorage` (`jwt` / refresh token) rather than `HttpOnly` SameSite cookies, any successful JavaScript execution within the origin remains able to read tokens across boundary **TB2**. This residual risk is explicitly bounded and mitigated by:
   - Short **15-minute** access token lifetimes minimizing exposure after token exfiltration.
   - Single-use **SHA-256 rotating refresh tokens** with automatic reuse detection and family revocation limiting persistent replay.
   - Defense-in-depth against script execution via strict **`Content-Security-Policy`** (`default-src 'self'; script-src 'self'; object-src 'none'; frame-ancestors 'none'`), React JSX escaping, and server-side input sanitization.

3. **Secret Injection & Runtime Key Hygiene:**  
   Environment-specific secrets (`JWT_SECRET`, `slotwise_app` database credentials, and Flyway migration admin credentials) must be injected strictly at runtime via `.env` (excluded from VCS via `.gitignore`), Docker secrets, or CI/deployment secret stores. Any static development keys committed to version control (such as default values in `application.yml`) must never be reused outside local sandbox environments and should be rotated immediately prior to deployment.
