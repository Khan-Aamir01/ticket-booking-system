import { useState } from 'react';
import { api } from '../api/client';

export default function MockPaymentScreen({
  token,
  booking,
  onFlowCompleted,
  onConflictRefresh,
}) {
  const [paymentMethod, setPaymentMethod] = useState('CARD');
  const [mockMode, setMockMode] = useState('SUCCESS');
  const [payment, setPayment] = useState(null);
  const [loading, setLoading] = useState(false);
  const [error, setError] = useState('');
  const [info, setInfo] = useState('');

  if (!booking) return null;

  async function handleInitiatePayment() {
    setLoading(true);
    setError('');
    setInfo('');
    try {
      const res = await api.initiatePayment(token, {
        bookingId: booking.id,
        paymentMethod,
        currency: 'INR',
        mockMode,
      });
      setPayment(res);
      if (res.status === 'SUCCESS') {
        setInfo(`Payment succeeded! Booking ${res.bookingReference} is CONFIRMED.`);
        onFlowCompleted();
      } else if (res.status === 'PENDING') {
        setInfo('Payment is PENDING at mock gateway. Trigger a simulated callback below.');
      } else {
        setError(res.failureReason || `Payment entered status ${res.status}`);
      }
    } catch (err) {
      if (err.status === 409) {
        onConflictRefresh(`409 Conflict during payment: ${err.message}`);
      } else {
        setError(err.message || 'Payment initiation failed');
      }
    } finally {
      setLoading(false);
    }
  }

  async function handleSimulateCallback(status) {
    if (!payment) return;
    setLoading(true);
    setError('');
    setInfo('');
    try {
      const res = await api.sendPaymentCallback(payment.id, {
        status,
        transactionReference: payment.transactionReference,
        failureReason: status === 'FAILED' ? 'Simulated user decline in UI' : null,
      });
      setPayment(res);
      if (res.status === 'SUCCESS') {
        setInfo(`Callback confirmed booking ${res.bookingReference}!`);
        onFlowCompleted();
      } else {
        setError(res.failureReason || `Callback moved payment to ${res.status}`);
      }
    } catch (err) {
      if (err.status === 409) {
        onConflictRefresh(`409 Conflict on callback (compensated/refunded): ${err.message}`);
      } else {
        setError(err.message || 'Callback failed');
      }
    } finally {
      setLoading(false);
    }
  }

  const isConfirmed = payment?.status === 'SUCCESS' || payment?.bookingStatus === 'CONFIRMED';
  const isPending = payment?.status === 'PENDING';

  return (
    <div className="card">
      <div className="card-header">
        <h3>Mock Payment Screen</h3>
        <span className={`badge ${isConfirmed ? 'badge-ok' : isPending ? 'badge-warn' : 'badge-ok'}`}>
          {payment ? `${payment.status} / ${payment.bookingStatus}` : booking.status}
        </span>
      </div>

      <div className="meta" style={{ marginBottom: 12 }}>
        <div><strong>Booking Ref:</strong> {booking.bookingReference} (ID #{booking.id})</div>
        <div><strong>Amount:</strong> ₹{booking.totalAmount}</div>
      </div>

      {info && <div className="alert alert-ok">{info}</div>}
      {error && <div className="alert alert-error">{error}</div>}

      {!isConfirmed && !isPending && (
        <div className="grid-main" style={{ gridTemplateColumns: '1fr 1fr', gap: 12, marginBottom: 12 }}>
          <div className="field">
            <label htmlFor="pay-method">Payment Method</label>
            <select id="pay-method" value={paymentMethod} onChange={(e) => setPaymentMethod(e.target.value)}>
              <option value="CARD">CARD</option>
              <option value="UPI">UPI</option>
              <option value="NET_BANKING">NET_BANKING</option>
              <option value="WALLET">WALLET</option>
            </select>
          </div>
          <div className="field">
            <label htmlFor="mock-mode">Mock Gateway Mode (X-Mock-Payment-Mode)</label>
            <select id="mock-mode" value={mockMode} onChange={(e) => setMockMode(e.target.value)}>
              <option value="SUCCESS">SUCCESS (Immediate Capture)</option>
              <option value="PENDING">PENDING (Async Webhook Simulation)</option>
              <option value="FAILURE">FAILURE (Decline)</option>
              <option value="LOST_RESPONSE">LOST_RESPONSE (Timeout &rarr; PENDING)</option>
            </select>
          </div>
        </div>
      )}

      <div className="row-actions">
        {!isConfirmed && !isPending && (
          <button type="button" className="btn-primary" disabled={loading} onClick={handleInitiatePayment}>
            {loading ? 'Processing...' : `Pay ₹${booking.totalAmount}`}
          </button>
        )}

        {isPending && (
          <>
            <button
              type="button"
              className="btn-success"
              disabled={loading}
              onClick={() => handleSimulateCallback('SUCCESS')}
            >
              Simulate Gateway Callback: SUCCESS
            </button>
            <button
              type="button"
              className="btn-danger"
              disabled={loading}
              onClick={() => handleSimulateCallback('FAILED')}
            >
              Simulate Gateway Callback: FAILED
            </button>
          </>
        )}
      </div>
    </div>
  );
}
