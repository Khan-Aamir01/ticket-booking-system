import { useEffect, useState } from 'react';
import { api } from '../api/client';

function formatCountdown(ms) {
  const totalSec = Math.max(0, Math.floor(ms / 1000));
  const mins = String(Math.floor(totalSec / 60)).padStart(2, '0');
  const secs = String(totalSec % 60).padStart(2, '0');
  return `${mins}:${secs}`;
}

export default function HoldCountdown({
  reservation,
  token,
  activeBooking,
  onBookingCreated,
  onHoldExpired,
  onConflictRefresh,
}) {
  const [remainingMs, setRemainingMs] = useState(() =>
    reservation?.expiresAt ? new Date(reservation.expiresAt).getTime() - Date.now() : 0
  );
  const [creating, setCreating] = useState(false);
  const [error, setError] = useState('');

  useEffect(() => {
    if (!reservation?.expiresAt) {
      setRemainingMs(0);
      return undefined;
    }
    const update = () => {
      const diff = new Date(reservation.expiresAt).getTime() - Date.now();
      setRemainingMs(diff);
    };
    update();
    const id = setInterval(update, 1000);
    return () => clearInterval(id);
  }, [reservation?.id, reservation?.expiresAt]);

  useEffect(() => {
    if (reservation && remainingMs <= 0 && !activeBooking) {
      onHoldExpired();
    }
  }, [remainingMs, reservation, activeBooking, onHoldExpired]);

  if (!reservation) return null;

  const isExpired = remainingMs <= 0;
  const isUrgent = remainingMs > 0 && remainingMs < 60_000;

  async function handleProceedToBooking() {
    setCreating(true);
    setError('');
    try {
      const booking = await api.createBooking(token, reservation.id);
      onBookingCreated(booking);
    } catch (err) {
      if (err.status === 409) {
        onConflictRefresh(`409 Conflict creating booking: ${err.message}`);
      } else {
        setError(err.message || 'Failed to create booking');
      }
    } finally {
      setCreating(false);
    }
  }

  return (
    <div className="card">
      <div className="card-header">
        <h3>Active Seat Hold</h3>
        <span className={`badge ${isExpired ? 'badge-err' : isUrgent ? 'badge-warn' : 'badge-ok'}`}>
          {isExpired ? 'EXPIRED' : reservation.status}
        </span>
      </div>

      <div className="countdown-box">
        <div>
          <div className="meta">Hold expires in</div>
          <div
            className="timer-value"
            style={{ color: isExpired ? '#fda4af' : isUrgent ? '#fcd34d' : '#6ee7b7' }}
          >
            {formatCountdown(remainingMs)}
          </div>
        </div>
        <div style={{ textAlign: 'right' }}>
          <div className="meta">Seats: {(reservation.seats || []).map((s) => s.seatNumber).join(', ')}</div>
          <div><strong>Total: ₹{reservation.totalAmount}</strong></div>
          <div className="meta">Token: {reservation.reservationToken}</div>
        </div>
      </div>

      {error && <div className="alert alert-error">{error}</div>}

      {!activeBooking && !isExpired && (
        <button
          type="button"
          className="btn-primary"
          disabled={creating}
          onClick={handleProceedToBooking}
        >
          {creating ? 'Creating Booking...' : 'Proceed to Mock Payment'}
        </button>
      )}
    </div>
  );
}
