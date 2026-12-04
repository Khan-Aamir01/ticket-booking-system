export class ApiHttpError extends Error {
  constructor(status, code, message, fieldErrors = null) {
    super(message || `HTTP ${status}`);
    this.name = 'ApiHttpError';
    this.status = status;
    this.code = code;
    this.fieldErrors = fieldErrors;
  }
}

export function newIdempotencyKey() {
  if (typeof crypto !== 'undefined' && crypto.randomUUID) {
    return crypto.randomUUID();
  }
  return `idem-${Date.now()}-${Math.random().toString(16).slice(2)}`;
}

async function request(path, { method = 'GET', token = null, body = null, extraHeaders = {} } = {}) {
  const headers = { ...extraHeaders };
  if (body !== null) {
    headers['Content-Type'] = 'application/json';
  }
  if (token) {
    headers['Authorization'] = `Bearer ${token}`;
  }

  const res = await fetch(path, {
    method,
    headers,
    body: body !== null ? JSON.stringify(body) : undefined,
  });

  const text = await res.text();
  let json = null;
  try {
    json = text ? JSON.parse(text) : null;
  } catch {
    json = null;
  }

  if (!res.ok) {
    const code = json?.code || `HTTP_${res.status}`;
    const msg = json?.message || res.statusText || `Request failed (${res.status})`;
    throw new ApiHttpError(res.status, code, msg, json?.fieldErrors || null);
  }

  return json?.data !== undefined ? json.data : json;
}

export const api = {
  login: (email, password) =>
    request('/api/auth/login', { method: 'POST', body: { email, password } }),

  register: (payload) =>
    request('/api/auth/register', { method: 'POST', body: payload }),

  getMovies: (title = '') => {
    const qs = new URLSearchParams({ page: '0', size: '50' });
    if (title.trim()) qs.set('title', title.trim());
    return request(`/api/movies?${qs.toString()}`);
  },

  getShows: (movieId = null) => {
    const qs = new URLSearchParams();
    if (movieId) qs.set('movieId', String(movieId));
    const query = qs.toString();
    return request(`/api/shows${query ? `?${query}` : ''}`);
  },

  getShowSeats: (showId) =>
    request(`/api/shows/${showId}/seats`),

  createReservation: (token, showId, showSeatIds, idempotencyKey = newIdempotencyKey()) =>
    request('/api/reservations', {
      method: 'POST',
      token,
      body: { showId, showSeatIds, idempotencyKey },
    }),

  createBooking: (token, reservationId, idempotencyKey = newIdempotencyKey()) =>
    request('/api/bookings', {
      method: 'POST',
      token,
      body: { reservationId, idempotencyKey },
    }),

  initiatePayment: (token, { bookingId, paymentMethod, currency = 'INR', mockMode = 'SUCCESS' }) =>
    request('/api/payments/initiate', {
      method: 'POST',
      token,
      extraHeaders: mockMode ? { 'X-Mock-Payment-Mode': mockMode } : {},
      body: {
        bookingId,
        paymentMethod,
        idempotencyKey: newIdempotencyKey(),
        currency,
      },
    }),

  sendPaymentCallback: (paymentId, { status, transactionReference, gatewayTransactionId = null, failureReason = null }) =>
    request(`/api/payments/${paymentId}/callback`, {
      method: 'POST',
      body: {
        status,
        transactionReference,
        gatewayTransactionId: gatewayTransactionId || `MOCK-CB-${Date.now()}`,
        failureReason,
        rawPayload: JSON.stringify({ simulatedFromUi: true, status }),
      },
    }),
};
