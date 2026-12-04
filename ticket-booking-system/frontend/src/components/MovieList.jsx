import { useEffect, useState } from 'react';
import { api } from '../api/client';

export default function MovieList({ selectedMovieId, onSelectMovie }) {
  const [movies, setMovies] = useState([]);
  const [search, setSearch] = useState('');
  const [loading, setLoading] = useState(false);
  const [error, setError] = useState('');

  async function fetchMovies(query = '') {
    setLoading(true);
    setError('');
    try {
      const page = await api.getMovies(query);
      const list = Array.isArray(page?.content) ? page.content : Array.isArray(page) ? page : [];
      setMovies(list);
    } catch (err) {
      setError(err.message || 'Failed to load movies');
    } finally {
      setLoading(false);
    }
  }

  useEffect(() => {
    fetchMovies('');
  }, []);

  function handleSearch(e) {
    e.preventDefault();
    fetchMovies(search);
  }

  return (
    <div className="card">
      <div className="card-header">
        <h3>Movies</h3>
        <button
          type="button"
          className="btn-secondary"
          onClick={() => onSelectMovie(null)}
        >
          All Shows
        </button>
      </div>

      <form onSubmit={handleSearch} className="row-actions" style={{ marginBottom: 10 }}>
        <input
          type="text"
          value={search}
          onChange={(e) => setSearch(e.target.value)}
          placeholder="Search movie title..."
          style={{ flex: 1 }}
        />
        <button type="submit" className="btn-secondary" disabled={loading}>
          Search
        </button>
      </form>

      {error && <div className="alert alert-error">{error}</div>}
      {loading && <div className="meta">Loading movies...</div>}

      <div className="list-stack">
        {!loading && movies.length === 0 && (
          <div className="meta">No movies found.</div>
        )}
        {movies.map((m) => (
          <button
            key={m.id}
            type="button"
            className={`list-item ${selectedMovieId === m.id ? 'active' : ''}`}
            onClick={() => onSelectMovie(m)}
          >
            <div><strong>{m.title}</strong></div>
            <div className="meta">
              {m.language} • {m.durationMinutes} min
              {m.rating ? ` • ${m.rating}` : ''}
              {Array.isArray(m.genres) && m.genres.length > 0 ? ` • ${m.genres.join(', ')}` : ''}
            </div>
          </button>
        ))}
      </div>
    </div>
  );
}
