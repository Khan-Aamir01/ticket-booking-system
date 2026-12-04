import { useCallback, useEffect, useMemo, useState } from 'react';
import { api } from '../api/client';

function sortSeatsInRow(a, b) {
  return String(a.seatNumber).localeCompare(String(b.seatNumber), undefined, { numeric: true });
}

export default function SeatMap({
  show,
  token,
  activeReservation,
  refreshTrigger,
  onReservationCreated,
}) {
  const [seats, setSeats] = useState([]);
  const [selectedIds, setSelectedIds] = useState([]);
  const [loading, setLoading] = useState(false);
  const [reserving, setReserving] = useState(false);
  const [error, setError] = useState('');
  const [conflictMsg, setConflictMsg] = useState('');
  const [lastUpdated, setLastUpdated] = useState(null);

  const loadSeats = useCallback(async ({ silent = false } = {}) => {
    if (!show?.id) return;
    if (!silent) setLoading(true);
    try {
      const data = await api.getShowSeats(show.id);
      const list = Array.isArray(data) ? data : [];
      setSeats(list);
      setLastUpdated(new Date());
      setSelectedIds((prev) =>
        prev.filter((id) => list.some((s) => s.id === id && s.status === 'AVAILABLE'))
      );
      if (!silent) setError('');
    } catch (err) {
      if (!silent) setError(err.message || 'Failed to load seat map');
    } finally {
      if (!silent) setLoading(false);
    }
  }, [show?.id]);

  // Reset selection & fetch immediately when show or refreshTrigger changes
  useEffect(() => {
    setSelectedIds([]);
    setConflictMsg('');
    loadSeats({ silent: false });
  }, [show?.id, refreshTrigger, loadSeats]);

  // Live status polling every 4 seconds
  useEffect(() => {
    if (!show?.id) return undefined;
    const timer = setInterval(() => {
      loadSeats({ silent: true });
    }, 4000);
    return () => clearInterval(timer);
  }, [show?.id, loadSeats]);

  const rows = useMemo(() => {
    const grouped = new Map();
    for (const seat of seats) {
      const rowKey = seat.seatRow || 'Row';
      if (!grouped.has(rowKey)) grouped.set(rowKey, []);
      grouped.get(rowKey).push(seat);
    }
    return Array.from(grouped.entries())
      .sort(([a], [b]) => a.localeCompare(b, undefined, { numeric: true }))
      .map(([rowLabel, rowSeats]) => [rowLabel, [...rowSeats].sort(sortSeatsInRow)]);
  }, [seats]);

  const selectedSeats = useMemo(
    () => seats.filter((s) => selectedIds.includes(s.id)),
    [seats, selectedIds]
  );

  const selectedTotal = useMemo(
    () => selectedSeats.reduce((sum, s) => sum + Number(s.price || 0), 0),
    [selectedSeats]
  );

  const counts = useMemo(() => {
    let available = 0;
    let held = 0;
    let booked = 0;
    for (const s of seats) {
      if (s.status === 'AVAILABLE') available++;
      else if (s.status === 'HELD' || s.status === 'LOCKED') held++;
      else if (s.status === 'BOOKED') booked++;
    }
    return { available, held, booked };
  }, [seats]);

  function toggleSeat(seat) {
    if (seat.status !== 'AVAILABLE' || activeReservation) return;
    setConflictMsg('');
    setSelectedIds((prev) =>
      prev.includes(seat.id)
        ? prev.filter((id) => id !== seat.id)
        : prev.length >= 20
          ? prev
          : [...prev, seat.id]
    );
  }

  async function handleHoldSeats() {
    if (!token || selectedIds.length === 0) return;
    setReserving(true);
    setError('');
    setConflictMsg('');
    try {
      const reservation = await api.createReservation(token, show.id, selectedIds);
      setSelectedIds([]);
      await loadSeats({ silent: true });
      onReservationCreated(reservation);
    } catch (err) {
      if (err.status === 409) {
        setConflictMsg(
          `409 Conflict: ${err.message} Seat map has been refreshed with live availability.`
        );
        setSelectedIds([]);
        await loadSeats({ silent: false });
      } else {
        setError(err.message || 'Could not reserve seats');
      }
    } finally {
      setReserving(false);
    }
  }

  if (!show) {
    return (
      <div className="card">
        <h3>Seat Map</h3>
        <p className="meta">Select a scheduled show to view live seat availability.</p>
      </div>
    );
  }

  return (
    <div className="card">
      <div className="card-header">
        <div>
          <h3>
            Seat Map — {show.movieTitle} ({show.screenName})
          </h3>
          <div className="meta">
            Available: {counts.available} • Held: {counts.held} • Booked: {counts.booked}
            {lastUpdated ? ` • Live sync ${lastUpdated.toLocaleTimeString()}` : ''}
          </div>
        </div>
        <button type="button" className="btn-secondary" onClick={() => loadSeats({ silent: false })} disabled={loading}>
          {loading ? 'Refreshing...' : 'Refresh Seats'}
        </button>
      </div>

      {conflictMsg && <div className="alert alert-warn">{conflictMsg}</div>}
      {error && <div className="alert alert-error">{error}</div>}

      <div className="seat-legend">
        <span className="legend-item"><span className="dot" style={{ background: '#10b981' }} /> Available</span>
        <span className="legend-item"><span className="dot" style={{ background: '#38bdf8' }} /> Selected</span>
        <span className="legend-item"><span className="dot" style={{ background: '#f59e0b' }} /> Held</span>
        <span className="legend-item"><span className="dot" style={{ background: '#f43f5e' }} /> Booked</span>
      </div>

      <div className="screen-bar">SCREEN THIS WAY</div>

      <div className="seat-rows">
        {rows.map(([rowLabel, rowSeats]) => (
          <div key={rowLabel} className="seat-row">
            <span className="row-label">{rowLabel}</span>
            {rowSeats.map((seat) => {
              const isSelected = selectedIds.includes(seat.id);
              const cls = isSelected
                ? 'seat-selected'
                : seat.status === 'AVAILABLE'
                  ? 'seat-available'
                  : seat.status === 'BOOKED'
                    ? 'seat-booked'
                    : 'seat-held';
              return (
                <button
                  key={seat.id}
                  type="button"
                  className={`seat-btn ${cls}`}
                  disabled={seat.status !== 'AVAILABLE' || Boolean(activeReservation)}
                  onClick={() => toggleSeat(seat)}
                  title={`${seat.seatNumber} (${seat.category}) - ₹${seat.price} [${seat.status}]`}
                >
                  <div>{seat.seatNumber}</div>
                  <div style={{ fontSize: '0.68rem', opacity: 0.85 }}>₹{seat.price}</div>
                </button>
              );
            })}
          </div>
        ))}
      </div>

      <div className="row-actions" style={{ justifyContent: 'space-between', marginTop: 14 }}>
        <div className="meta">
          {selectedSeats.length > 0
            ? `Selected (${selectedSeats.length}): ${selectedSeats.map((s) => s.seatNumber).join(', ')} • Total ₹${selectedTotal.toFixed(2)}`
            : 'Click available seats to select (max 20)'}
        </div>
        <button
          type="button"
          className="btn-primary"
          disabled={!token || selectedIds.length === 0 || reserving || Boolean(activeReservation)}
          onClick={handleHoldSeats}
        >
          {!token
            ? 'Login to Hold Seats'
            : reserving
              ? 'Reserving...'
              : `Hold Selected Seats (${selectedIds.length})`}
        </button>
      </div>
    </div>
  );
}
