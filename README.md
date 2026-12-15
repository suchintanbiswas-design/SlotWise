<div align="center">

# 🏛️ SlotWise

**Campus Resource Booking Platform**

A modern, full-stack web application for discovering, reserving, and managing campus rooms, labs, and facilities — built with React, Spring Boot, and PostgreSQL.

[![CI](https://github.com/suchintanbiswas-design/SlotWise/actions/workflows/ci.yml/badge.svg)](https://github.com/suchintanbiswas-design/SlotWise/actions/workflows/ci.yml)
![Java](https://img.shields.io/badge/Java-21-blue?logo=openjdk)
![Spring Boot](https://img.shields.io/badge/Spring%20Boot-3.4-6DB33F?logo=springboot&logoColor=white)
![React](https://img.shields.io/badge/React-19-61DAFB?logo=react&logoColor=white)
![PostgreSQL](https://img.shields.io/badge/PostgreSQL-16-4169E1?logo=postgresql&logoColor=white)
![Docker](https://img.shields.io/badge/Docker-Compose-2496ED?logo=docker&logoColor=white)

</div>

---

## 📋 Overview

SlotWise streamlines campus resource management for students, faculty, and administrators at VIT Chennai. Users can browse available spaces — from computer labs to auditoriums — and reserve them through a clean, intuitive interface. The backend enforces **database-level double-booking prevention** using PostgreSQL GiST exclusion constraints alongside pessimistic write locking, guaranteeing reservation integrity even under concurrent load.

### Key Features

- **JWT & Rotating Refresh Session Security** — Short-lived 15-minute access JWTs (`jti`, `ver`) paired with single-use SHA-256 refresh tokens, reuse detection, logout revocation, brute-force lockout, and per-IP sliding-window rate limiting.
- **RBAC + ABAC Access Control** — `STUDENT`, `FACULTY`, and `ADMIN` role enforcement via `@PreAuthorize`, backed by `BookingPolicyEvaluator` attribute checks and strict IDOR ownership validation.
- **Real-Time Resource Discovery** — Filterable 3-column resource grid with search, type, building, and capacity filters.
- **Interactive Booking Flow** — Date strip + time slot chip selector with conflict visualization and one-click reservation.
- **Admin Approval Workflow** — Faculty and admin users can review and approve/reject bookings scoped to their campus and department boundaries.
- **Concurrency-Safe Reservations** — Pessimistic row locking (`PESSIMISTIC_WRITE`) plus PostgreSQL `btree_gist` exclusion constraints prevent double-booking at both application and database layers.
- **Tamper-Evident Audit Logging** — Append-only `audit_logs` hash-chained via SHA-256 with automatic secret redaction and admin chain verification.
- **Light / Dark Mode** — Fully responsive theme toggle with `localStorage` persistence.
- **Dockerized Stack** — Single `docker-compose up` spins up the entire application (PostgreSQL with least-privilege runtime role, Spring Boot, Nginx-served React).
- **CI/CD & Security Pipeline** — GitHub Actions workflow for automated backend integration/security tests (Testcontainers), frontend build, `npm audit`, and Trivy vulnerability scanning.

---

## 🛠️ Tech Stack

| Layer            | Technology                                                                                 |
|------------------|--------------------------------------------------------------------------------------------|
| **Frontend**     | React 19, TypeScript, Vite, Tailwind CSS 3, React Router 7, TanStack Query, Lucide Icons  |
| **Backend**      | Java 21, Spring Boot 3.4, Spring Security 6, Spring Data JPA, JJWT 0.12.3                 |
| **Database**     | PostgreSQL 16 with `btree_gist` exclusion constraints, Flyway migrations (`V1–V7`), least-privilege runtime role |
| **Infra**        | Docker, Docker Compose, Nginx (hardened CSP/headers), GitHub Actions CI + Trivy + `npm audit` |
| **Architecture** | Modular Monolith (`auth`, `booking`, `resource`, `user`, `admin`, `common` modules)       |

---

## 🔒 Security Architecture & Hardening

SlotWise implements layered defense-in-depth across client edge, API runtime, authorization, and persistence. See the full [STRIDE Threat Model](docs/THREAT_MODEL.md) and [Security Hardening Report](docs/SECURITY_REPORT.md) for detailed design and threat mappings.

- **Authentication & Session Lifecycle**: `BCryptPasswordEncoder(12)` password hashing; registration password policy requiring 10–72 characters with uppercase, lowercase, digit, and special character; 15-minute access JWTs carrying `jti` and `ver` (`tokenVersion`) claims; single-use 256-bit SHA-256 hashed refresh tokens stored in `refresh_tokens` with family-wide replay/reuse detection; explicit logout revocation; per-IP sliding-window rate limiting (`429 Too Many Requests` + `Retry-After`) in `AuthRateLimitFilter`; and temporary account lockout (`423 Locked` after 5 consecutive failed logins).
- **Access Control (RBAC + ABAC + IDOR Protection)**: Method-level `@PreAuthorize` RBAC (`STUDENT`, `FACULTY`, `ADMIN`) paired with `BookingPolicyEvaluator` attribute-based policies (campus, department, and high-impact venue scoping for `FACULTY` approvals; department-restricted resource booking for students; active-resource visibility checks preventing enumeration via `404`; strict immutable owner UUID verification on booking cancellation; and valid booking lifecycle state transitions).
- **Application & Database Defense-in-Depth**: 100% parameterized Spring Data JPA / JPQL queries alongside PostgreSQL `btree_gist` exclusion constraints (`no_overlapping_active_bookings`) and `PESSIMISTIC_WRITE` row locks; server-side `InputSanitizer` stripping ASCII control characters and HTML tags; strict security headers (`Content-Security-Policy`, `Strict-Transport-Security`, `X-Frame-Options: DENY`, `X-Content-Type-Options: nosniff`, `Referrer-Policy`, `Permissions-Policy`) across both Spring Security and Nginx (`server_tokens off`); externalized CORS origin validation; and a least-privilege PostgreSQL runtime role (`slotwise_app`, DML-only without `DROP`/`TRUNCATE`/`ALTER`) separated from the Flyway migration owner (`slotwise`).
- **Tamper-Evident Audit Logging**: Append-only `audit_logs` table (`UPDATE`/`DELETE` revoked from `slotwise_app`) using SHA-256 cryptographic hash chaining (`prev_hash` → `entry_hash`) serialized across concurrent `REQUIRES_NEW` transactions, automatic `SecretRedactor` masking for tokens/passwords, and `GET /api/v1/admin/audit-logs/verify` chain integrity verification.
- **Automated Security Verification**: Verified by [`SecurityHardeningIntegrationTest.java`](backend/src/test/java/com/slotwise/SecurityHardeningIntegrationTest.java) (`MockMvc` + PostgreSQL 16 Testcontainers) and automated GitHub Actions vulnerability scanning (`npm audit --audit-level=high` + Trivy filesystem scan).

---

## 📁 Project Structure

```
SlotWise/
├── backend/                          # Spring Boot REST API
│   ├── src/main/java/com/slotwise/
│   │   ├── auth/                     # Login, register, JWT & rotating refresh token service
│   │   ├── booking/                  # Booking entity, service, controller
│   │   ├── resource/                 # Campus resource management
│   │   ├── user/                     # User entity and repository
│   │   ├── admin/                    # Admin approval & audit endpoints
│   │   └── common/                   # Security config, ABAC policy, audit logs, sanitization, exception handling
│   ├── src/main/resources/
│   │   ├── application.yml           # Spring configuration
│   │   └── db/migration/             # Flyway SQL migrations (V1–V7)
│   ├── src/test/java/com/slotwise/
│   │   ├── TestcontainersConfiguration.java       # Shared PostgreSQL 16 Testcontainer bean
│   │   ├── SlotWiseApplicationTests.java          # Context startup test
│   │   ├── SecurityHardeningIntegrationTest.java  # SQLi, XSS, ABAC/IDOR, lockout, rate-limit, replay & audit tests
│   │   └── booking/service/BookingConcurrencyTest.java
│   └── Dockerfile                    # Multi-stage JDK → JRE build
│
├── frontend/                         # React SPA
│   ├── src/
│   │   ├── pages/                    # Login, Register, Dashboard, Resources, Bookings, AdminDashboard
│   │   ├── components/               # Layout, AdminRoute, ProtectedRoute, RoomSelector, TimeSlotSelector
│   │   ├── context/                  # AuthContext, ThemeContext
│   │   ├── hooks/                    # useBookingData, useAdminData (TanStack Query)
│   │   └── api/                      # Axios instance with JWT & single-flight refresh interceptor
│   ├── nginx.conf                    # SPA routing + CSP & security headers
│   └── Dockerfile                    # Multi-stage Node → Nginx build
│
├── docker/
│   └── postgres/
│       └── init-least-privilege.sh   # Creates non-superuser slotwise_app PostgreSQL runtime role
├── docs/
│   ├── THREAT_MODEL.md               # Production STRIDE threat model
│   └── SECURITY_REPORT.md            # Before vs. After security posture & verification report
├── .github/workflows/ci.yml          # GitHub Actions pipeline (Maven, npm audit, build, Trivy)
├── docker-compose.yml                # Full-stack orchestration
└── .env.example                      # Environment variable template
```

---

## 🚀 Local Setup

### Prerequisites

| Tool               | Version   |
|--------------------|-----------|
| **Docker Desktop** | 20.10+    |
| **Docker Compose** | v2+       |
| Git                | Any       |

> [!NOTE]
> Docker is the **only** prerequisite. You do not need Java, Node.js, or PostgreSQL installed locally — everything runs inside containers.

### 1. Clone the Repository

```bash
git clone https://github.com/suchintanbiswas-design/SlotWise.git
cd SlotWise
```

### 2. Configure Environment Variables (Optional)

Copy the example file and adjust values if needed:

```bash
cp .env.example .env
```

The default values in `docker-compose.yml` work out of the box, so this step is optional for local development.

> [!IMPORTANT]
> In any non-local or production deployment, **you must override** `JWT_SECRET` (high-entropy 256-bit+ Base64 secret), `DB_APP_USER` / `DB_APP_PASSWORD` (along with `POSTGRES_PASSWORD`), and `CORS_ALLOWED_ORIGINS` via `.env` or secret manager injection rather than using local development defaults.

### 3. Start the Entire Stack

```bash
docker-compose up --build -d
```

This single command will:
1. **Pull** the PostgreSQL 16 image, initialize the least-privilege `slotwise_app` runtime role, and start the database on port `5433`.
2. **Build** the Spring Boot backend (multi-stage Maven → JRE) and start it on port `8080`.
3. **Build** the React frontend (multi-stage Node → Nginx) and serve it on port `5173`.
4. **Run Flyway migrations** automatically on backend startup (V1 → V7) under migration owner credentials while running application queries as `slotwise_app`.

### 4. Access the Application

| Service        | URL                                                     |
|----------------|---------------------------------------------------------|
| **Frontend**   | http://localhost:5173                                   |
| **Backend API**| http://localhost:8080/api/v1                            |
| **PostgreSQL** | `localhost:5433` (app user: `slotwise_app`, db: `slotwise_db`) |

### 5. Create an Account

1. Open http://localhost:5173 in your browser.
2. Click **"Create an account"** on the login page.
3. Register with an email and strong password (10–72 characters containing uppercase, lowercase, digit, and special character).
4. You'll be redirected to the Dashboard automatically.

### 6. Stop the Stack

```bash
docker-compose down
```

To also wipe the database volume (fresh start):

```bash
docker-compose down -v
```

---

## 🔌 API Endpoints

| Method | Endpoint                                | Auth            | Description                                              |
|--------|-----------------------------------------|-----------------|----------------------------------------------------------|
| POST   | `/api/v1/auth/register`                 | Public          | Create a new user account (`STUDENT` role enforced)      |
| POST   | `/api/v1/auth/login`                    | Public          | Authenticate and receive access JWT + refresh token      |
| POST   | `/api/v1/auth/refresh`                  | Public          | Rotate single-use refresh token and issue new access JWT |
| POST   | `/api/v1/auth/logout`                   | Public / Bearer | Revoke user refresh tokens and increment `tokenVersion`  |
| GET    | `/api/v1/resources`                     | Bearer          | List all active campus resources                         |
| GET    | `/api/v1/resources/{id}`                | Bearer          | Get resource details by ID (ABAC visibility enforced)    |
| GET    | `/api/v1/bookings/me`                   | Bearer          | Get current user's bookings                              |
| POST   | `/api/v1/bookings`                      | Bearer          | Create a new reservation                                 |
| POST   | `/api/v1/bookings/{id}/cancel`          | Bearer          | Cancel an existing reservation (owner IDOR verified)     |
| GET    | `/api/v1/admin/bookings/pending`        | Admin / Faculty | List pending approval requests within ABAC scope         |
| POST   | `/api/v1/admin/bookings/{id}/approve`   | Admin / Faculty | Approve a booking within ABAC scope                      |
| POST   | `/api/v1/admin/bookings/{id}/reject`    | Admin / Faculty | Reject a booking within ABAC scope                       |
| GET    | `/api/v1/admin/audit-logs`              | Admin           | List the 50 most recent tamper-evident audit log entries |
| GET    | `/api/v1/admin/audit-logs/verify`       | Admin           | Verify SHA-256 cryptographic hash-chain integrity        |

---

## 🔧 Development (Without Docker)

If you prefer running services directly on your host machine:

### Backend

```bash
cd backend

# Ensure PostgreSQL is running on localhost:5432
# Database: slotwise_db, User: slotwise, Password: slotwise_secret

./mvnw spring-boot:run
```

### Frontend

```bash
cd frontend
npm install
npm run dev
```

The Vite dev server starts on http://localhost:5173 with hot module replacement.

---

## 🧪 Running Tests

### Backend (Integration & Security Tests with Testcontainers)

```bash
cd backend
./mvnw clean verify
```

> [!IMPORTANT]
> Backend tests use **Testcontainers** and require Docker to be running. A real PostgreSQL 16 container is spun up automatically during the test lifecycle.

### Frontend (Vulnerability Audit & Build Verification)

```bash
cd frontend
npm audit --audit-level=high   # Check dependencies for high/critical advisories
npm run build                  # TypeScript compilation + Vite production build
```

---

## ⚠️ Troubleshooting

### 500 / 401 Errors on Login / Register After DB Reset (`UsernameNotFoundException`)

If you encounter unexpected authentication errors when trying to log in or register — especially after a database reset (`docker-compose down -v`) — the issue is almost always a **stale JWT or refresh token** stored in your browser's local storage.

**Fix:**

1. Open your browser's Developer Tools (F12).
2. Navigate to **Application** → **Local Storage** → `http://localhost:5173`.
3. Delete the `jwt`, `refresh_token`, and `user` entries (or click **Clear All**).
4. Refresh the page and try logging in again.

> [!TIP]
> This happens because an old JWT or refresh token references a user record or `tokenVersion` that no longer exists in the freshly reset database. Clearing local storage forces a clean authentication.

### Flyway Migration Version Conflict

If the backend fails to start with a Flyway error about duplicate versions, ensure your migration files are numbered sequentially (`V1` through `V7`):

```
V1__init_resources.sql
V2__init_users_and_bookings.sql
V3__add_more_campus_resources.sql
V4__auth_security_and_refresh_tokens.sql
V5__abac_attributes_and_resource_policies.sql
V6__grant_least_privilege_app_role.sql
V7__create_audit_logs.sql
```

Run `docker-compose down -v && docker-compose up --build -d` to reset the database and re-apply all migrations cleanly.

### Port Conflicts

| Default Port | Service    | Override                                           |
|--------------|------------|----------------------------------------------------|
| 5433         | PostgreSQL | Change in `docker-compose.yml` under `db.ports`    |
| 8080         | Backend    | Change in `docker-compose.yml` under `backend.ports` |
| 5173         | Frontend   | Change in `docker-compose.yml` under `frontend.ports` |

---

## 📸 Screenshots

### Authentication
![Login Screen](docs/screenshots/login.png)

### Dashboard Overview
![Dashboard](docs/screenshots/dashboard.png)

### Resource Catalog & Booking
![Find Resources](docs/screenshots/resources.png)

### Reservations Management
![My Bookings](docs/screenshots/bookings.png)

### Administrative Approvals
![Admin Dashboard](docs/screenshots/admin.png)

---

## 🗺️ Roadmap

- [ ] Email notifications for booking confirmations and approvals
- [ ] Google Calendar integration
- [ ] Resource usage analytics dashboard
- [ ] QR code check-in for reservations
- [ ] Mobile-responsive progressive web app (PWA)

---

## 📄 License

This project is licensed under the [MIT License](LICENSE).

---

<div align="center">
  <sub>Built with ☕ and ⚛️ by <a href="https://github.com/suchintanbiswas-design">Suchintan Biswas</a></sub>
</div>
