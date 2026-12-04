import { useEffect, useState } from 'react';
import { api } from '../api/client';

export default function ShowList({ selectedMovie, selectedShowId, onSelectShow }) {
  const [shows, setShows] = useState([]);
  const [loading, setLoading] = useState(false);
  const [error, setError] = useState('');

  async function loadShows() {
    setLoading(true);
    setError('');
    try {
      const list = await api.getShows(selectedMovie?.id ?? null);
      setShows(Array.isArray(list) ? list : []);
    } catch (err) {
      setError(err.message || 'Failed to load shows');
    } finally {
      setLoading(false);
    }
  }

  useEffect(() => {
    loadShows();
  }, [selectedMovie?.id]);

  return (
    <div className="card">
      <div className="card-header">
        <h3>{selectedMovie ? `Shows: ${selectedMovie.title}` : 'All Upcoming Shows'}</h3>
        <button type="button" className="btn-secondary" onClick={loadShows} disabled={loading}>
          Refresh
        </button>
      </div>

      {error && <div className="alert alert-error">{error}</div>}
      {loading && <div className="meta">Loading shows...</div>}

      <div className="list-stack">
        {!loading && shows.length === 0 && (
          <div className="meta">No scheduled shows available.</div>
        )}
        {shows.map((s) => (
          <button
            key={s.id}
            type="button"
            className={`list-item ${selectedShowId === s.id ? 'active' : ''}`}
            onClick={() => onSelectShow(s)}
          >
            <div style={{ display: 'flex', justifyContent: 'space-between', gap: 8 }}>
              <strong>{s.movieTitle}</strong>
              <span className={`badge ${s.availableSeats > 0 ? 'badge-ok' : 'badge-err'}`}>
                {s.availableSeats}/{s.totalSeats} free
              </span>
            </div>
            <div className="meta">
              {s.theatreName} ({s.theatreCity}) • {s.screenName} [{s.screenType}]
            </div>
            <div className="meta">
              {s.formattedStartTime || new Date(s.startTime).toLocaleString()} • Base ₹{s.basePrice}
            </div>
          </button>
        ))}
      </div>
    </div>
  );
}
