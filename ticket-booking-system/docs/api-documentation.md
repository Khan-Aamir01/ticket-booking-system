# REST API Documentation

## 1. Conventions, Security & Envelopes

- **Base URL:** `http://localhost:8080`
- **Authentication:** Stateless Bearer JWT (`Authorization: Bearer <accessToken>`). Public endpoints are explicitly allowlisted in `SecurityConfig`; all other `/api/**` endpoints require authentication.
- **Observability Headers:** Requests propagate or generate `X-Correlation-Id` (`CorrelationIdFilter`).
- **CORS Allowed Headers:** `Authorization`, `Content-Type`, `Idempotency-Key` (exposes `Retry-After`).

### Standard Success Envelope (`ApiResponse<T>`)
```json
{
  "success": true,
  "message": "Operation successful",
  "data": {},
  "timestamp": "2026-12-04T13:30:00Z"
}
```

### Standard Error Envelope (`ApiError`)
```json
{
  "timestamp": "2026-12-04T13:30:00Z",
  "status": 409,
  "code": "SEAT_UNAVAILABLE",
  "message": "One or more selected seats are no longer available",
  "path": "/api/reservations",
  "fieldErrors": {}
}
```

| HTTP Status | Meaning |
| :--- | :--- |
| `200 OK` / `201 Created` | Request succeeded |
| `400 Bad Request` | Jakarta bean validation error (`fieldErrors`), malformed JSON, or invalid argument |
| `401 Unauthorized` | Missing/expired/invalid JWT or bad login credentials |
| `403 Forbidden` | Authenticated user lacks required role or resource ownership |
| `404 Not Found` | Domain resource not found |
| `409 Conflict` | Seat already held/booked, optimistic locking collision, duplicate resource, or invalid state transition |
| `429 Too Many Requests` | Login rate limit exceeded (`Retry-After` header returned) |
| `500 Internal Server Error` | Unhandled server exception |

---

## 2. Authentication & Users

### AuthController (`/api/auth` — Public)
| Method | Path | Request Body (`@Valid`) | Response (`ApiResponse<T>`) | Notes |
| :--- | :--- | :--- | :--- | :--- |
| `POST` | `/api/auth/register` | `RegisterRequest` (`email`, `password`, `fullName`, `phone`, optional role per rules) | `201` `AuthResponse` | Creates account + returns access/refresh tokens |
| `POST` | `/api/auth/login` | `LoginRequest` (`email`, `password`) | `200` `AuthResponse` | Protected by `LoginRateLimitFilter` |
| `POST` | `/api/auth/refresh` | `RefreshTokenRequest` (`refreshToken`) | `200` `AuthResponse` | Rotates SHA-256 hashed refresh token |
| `POST` | `/api/auth/logout` | `RefreshTokenRequest` (`refreshToken`) | `200` `Void` | Revokes refresh token |

### UserController (`/api/users`)
| Method | Path | Auth / Role | Request / Params | Response |
| :--- | :--- | :--- | :--- | :--- |
| `GET` | `/api/users/me` | Authenticated | — | `200` `UserProfileResponse` |
| `PUT` | `/api/users/me` | Authenticated | `UpdateUserRequest` | `200` `UserProfileResponse` |
| `GET` | `/api/users/admin-only` | `ADMIN` | — | `200` `Map<String, String>` |

---

## 3. Catalog: Movies, Theatres, Screens, Seats & Shows

### MovieController (`/api/movies`)
| Method | Path | Auth / Role | Params / Body | Response |
| :--- | :--- | :--- | :--- | :--- |
| `GET` | `/api/movies` | Public | Query: `title`, `language`, `genre`, Spring `Pageable` | `200` `PageResponse<MovieResponse>` |
| `GET` | `/api/movies/{movieId}` | Public | Path: `movieId` | `200` `MovieResponse` |
| `POST` | `/api/movies` | `ADMIN` | `CreateMovieRequest` | `201` `MovieResponse` |
| `PUT` | `/api/movies/{movieId}` | `ADMIN` | `UpdateMovieRequest` | `200` `MovieResponse` |
| `DELETE` | `/api/movies/{movieId}` | `ADMIN` | Path: `movieId` | `200` `Void` |

### TheatreController (`/api/theatres`) & ScreenController (`/api/screens`)
| Method | Path | Auth / Role | Params / Body | Response |
| :--- | :--- | :--- | :--- | :--- |
| `GET` | `/api/theatres` | Public | — | `200` `List<TheatreResponse>` |
| `GET` | `/api/theatres/{id}` | Public | Path: `id` | `200` `TheatreResponse` |
| `POST` | `/api/theatres` | `ADMIN` | `CreateTheatreRequest` | `201` `TheatreResponse` |
| `POST` | `/api/theatres/{id}/screens` | `ADMIN`, `THEATRE_MANAGER` | `CreateScreenRequest` | `201` `ScreenResponse` |
| `GET` | `/api/theatres/{id}/screens` | Public | Path: `id` | `200` `List<ScreenResponse>` |
| `GET` | `/api/screens/{id}` | Public | Path: `id` | `200` `ScreenResponse` |
| `DELETE` | `/api/screens/{id}` | `ADMIN`, `THEATRE_MANAGER` | Path: `id` | `200` `Void` |
| `POST` | `/api/screens/{id}/seats` | `ADMIN`, `THEATRE_MANAGER` | `BulkSeatLayoutRequest` (rows + `SeatType`) | `201` `SeatLayoutResponse` |
| `GET` | `/api/screens/{id}/seats` | Public | Path: `id` | `200` `SeatLayoutResponse` |

### ShowController
| Method | Path | Auth / Role | Params / Body | Response |
| :--- | :--- | :--- | :--- | :--- |
| `POST` | `/api/shows` | `ADMIN`, `THEATRE_MANAGER` | `CreateShowRequest` | `201` `ShowResponse` |
| `GET` | `/api/shows` | Public | Query: `movieId`, `theatreId`, `screenId`, `date` (ISO date), `timeZone` | `200` `List<ShowResponse>` |
| `GET` | `/api/shows/{id}` | Public | Query: `timeZone` | `200` `ShowResponse` |
| `GET` | `/api/shows/{showId}/seats` | Public | Path: `showId` | `200` `List<ShowSeatResponse>` |
| `GET` | `/api/movies/{movieId}/shows` | Public | Path: `movieId`, Query: `timeZone` | `200` `List<ShowResponse>` |

---

## 4. Checkout Pipeline: Reservations, Bookings & Payments

### ReservationController (`/api/reservations`)
| Method | Path | Auth / Role | Request / Params | Response |
| :--- | :--- | :--- | :--- | :--- |
| `POST` | `/api/reservations` | Authenticated | `CreateReservationRequest` (`showId`, `showSeatIds` max 20, `idempotencyKey`) | `201` `ReservationResponse` (`409` on seat conflict) |
| `GET` | `/api/reservations/{id}` | Authenticated (Owner/Admin) | Path: `id` | `200` `ReservationResponse` |
| `GET` | `/api/reservations/token/{token}` | Authenticated (Owner/Admin) | Path: `token` | `200` `ReservationResponse` |

### BookingController (`/api/bookings`)
| Method | Path | Auth / Role | Request / Params | Response |
| :--- | :--- | :--- | :--- | :--- |
| `POST` | `/api/bookings` | Authenticated | `CreateBookingRequest` (`reservationId`, `idempotencyKey`) | `201` `BookingResponse` (`PENDING_PAYMENT`) |
| `GET` | `/api/bookings/{id}` | Authenticated (Owner/Admin) | Path: `id` | `200` `BookingResponse` |
| `GET` | `/api/bookings/my` | Authenticated | `Pageable` (`size=10`, sort `bookingTime DESC`) | `200` `Page<BookingResponse>` |
| `POST` | `/api/bookings/{id}/cancel` | Authenticated (Owner/Admin) | Optional `CancelBookingRequest` (`reason`) | `200` `BookingResponse` (releases seats + triggers outside-Tx refund if paid) |

### PaymentController (`/api/payments`)
| Method | Path | Auth / Role | Request / Params | Response |
| :--- | :--- | :--- | :--- | :--- |
| `POST` | `/api/payments/initiate` | Authenticated | `InitiatePaymentRequest` (`bookingId`, `paymentMethod` `CARD\|UPI\|NET_BANKING\|WALLET`, `idempotencyKey`, 3-letter `currency`) | `201` `PaymentResponse` (`409` if hold expired & compensated) |
| `POST` | `/api/payments/{paymentId}/callback` | Public Webhook (PermitAll) | `PaymentCallbackRequest` (`status` `SUCCESS\|FAILED`, `transactionReference`, `gatewayTransactionId`, `failureReason`, `rawPayload`) | `200` `PaymentResponse` (idempotent duplicate handling; `409` if compensated) |
| `GET` | `/api/payments/{paymentId}` | Authenticated (Owner/Admin) | Path: `paymentId` | `200` `PaymentResponse` |
| `GET` | `/api/payments/booking/{bookingId}` | Authenticated (Owner/Admin) | Path: `bookingId` | `200` `List<PaymentResponse>` |

---

## 5. Operations & Actuator (`/actuator`)

- **Exposed endpoints (`application.yml`):** `health` (public, `show-details: when_authorized`, liveness/readiness probes enabled), `info`, `metrics`, `prometheus` (`ADMIN` role required via `SecurityConfig`).
- **Custom & Pool Metrics:** `reservation_attempts`, `reservation_conflicts`, `reservations_expired`, `bookings_confirmed`, `payment_failures`, `outbox_pending_count`, expiry batch duration, and `hikaricp.connections.*`.
