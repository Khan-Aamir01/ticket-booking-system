import { useCallback, useState } from 'react';
import AuthPanel from './components/AuthPanel';
import MovieList from './components/MovieList';
import ShowList from './components/ShowList';
import SeatMap from './components/SeatMap';
import HoldCountdown from './components/HoldCountdown';
import MockPaymentScreen from './components/MockPaymentScreen';

const AUTH_STORAGE_KEY = 'ticket_booking_auth';

function readStoredAuth() {
  try {
    const raw = localStorage.getItem(AUTH_STORAGE_KEY);
    return raw ? JSON.parse(raw) : null;
  } catch {
    return null;
  }
}

export default function App() {
  const [auth, setAuth] = useState(readStoredAuth);
  const [selectedMovie, setSelectedMovie] = useState(null);
  const [selectedShow, setSelectedShow] = useState(null);
  const [activeReservation, setActiveReservation] = useState(null);
  const [activeBooking, setActiveBooking] = useState(null);
  const [banner, setBanner] = useState('');
  const [seatRefreshTrigger, setSeatRefreshTrigger] = useState(0);

  const bumpSeatRefresh = useCallback(() => {
    setSeatRefreshTrigger((n) => n + 1);
  }, []);

  function handleAuthenticated(authData) {
    setAuth(authData);
    localStorage.setItem(AUTH_STORAGE_KEY, JSON.stringify(authData));
    setBanner('');
  }

  function handleLogout() {
    setAuth(null);
    localStorage.removeItem(AUTH_STORAGE_KEY);
    setActiveReservation(null);
    setActiveBooking(null);
  }

  function handleSelectMovie(movie) {
    setSelectedMovie(movie);
    setSelectedShow(null);
    setActiveReservation(null);
    setActiveBooking(null);
    setBanner('');
  }

  function handleSelectShow(show) {
    setSelectedShow(show);
    setActiveReservation(null);
    setActiveBooking(null);
    setBanner('');
  }

  const handleHoldExpired = useCallback(() => {
    setActiveReservation(null);
    setActiveBooking(null);
    setBanner('Seat hold expired — seat map refreshed.');
    bumpSeatRefresh();
  }, [bumpSeatRefresh]);

  const handleConflictRefresh = useCallback((message) => {
    setActiveReservation(null);
    setActiveBooking(null);
    setBanner(`${message} Seat map refreshed.`);
    bumpSeatRefresh();
  }, [bumpSeatRefresh]);

  const handlePaymentFlowCompleted = useCallback(() => {
    bumpSeatRefresh();
  }, [bumpSeatRefresh]);

  function handleStartNewBooking() {
    setActiveReservation(null);
    setActiveBooking(null);
    setBanner('');
    bumpSeatRefresh();
  }

  return (
    <div className="app-shell">
      <header className="topbar">
        <div className="brand">
          <h1>Ticket Booking Client</h1>
          <span>Spring Boot + Oracle 23c + Live Seat Map</span>
        </div>
        <div className="row-actions">
          {(activeReservation || activeBooking) && (
            <button type="button" className="btn-secondary" onClick={handleStartNewBooking}>
              Reset Checkout / Book Another
            </button>
          )}
        </div>
      </header>

      {banner && <div className="alert alert-warn">{banner}</div>}

      <div className="grid-main">
        <aside>
          <AuthPanel
            auth={auth}
            onAuthenticated={handleAuthenticated}
            onLogout={handleLogout}
          />
          <MovieList
            selectedMovieId={selectedMovie?.id ?? null}
            onSelectMovie={handleSelectMovie}
          />
        </aside>

        <main>
          <ShowList
            selectedMovie={selectedMovie}
            selectedShowId={selectedShow?.id ?? null}
            onSelectShow={handleSelectShow}
          />

          <HoldCountdown
            reservation={activeReservation}
            token={auth?.token || null}
            activeBooking={activeBooking}
            onBookingCreated={(b) => setActiveBooking(b)}
            onHoldExpired={handleHoldExpired}
            onConflictRefresh={handleConflictRefresh}
          />

          <MockPaymentScreen
            token={auth?.token || null}
            booking={activeBooking}
            onFlowCompleted={handlePaymentFlowCompleted}
            onConflictRefresh={handleConflictRefresh}
          />

          <SeatMap
            show={selectedShow}
            token={auth?.token || null}
            activeReservation={activeReservation}
            refreshTrigger={seatRefreshTrigger}
            onReservationCreated={(res) => {
              setBanner('');
              setActiveReservation(res);
            }}
          />
        </main>
      </div>
    </div>
  );
}
