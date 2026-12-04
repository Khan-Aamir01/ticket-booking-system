import { useState } from 'react';
import { api } from '../api/client';

export default function AuthPanel({ auth, onAuthenticated, onLogout }) {
  const [mode, setMode] = useState('login');
  const [email, setEmail] = useState('');
  const [password, setPassword] = useState('');
  const [fullName, setFullName] = useState('');
  const [phone, setPhone] = useState('');
  const [loading, setLoading] = useState(false);
  const [error, setError] = useState('');

  if (auth?.token) {
    return (
      <div className="card">
        <div className="card-header">
          <h3>Signed In</h3>
          <span className="badge badge-ok">{auth.role || 'CUSTOMER'}</span>
        </div>
        <div className="meta" style={{ marginBottom: 10 }}>
          <div><strong>{auth.fullName}</strong></div>
          <div>{auth.email}</div>
        </div>
        <button type="button" className="btn-secondary" onClick={onLogout}>
          Logout
        </button>
      </div>
    );
  }

  async function handleSubmit(e) {
    e.preventDefault();
    setError('');
    setLoading(true);
    try {
      const data =
        mode === 'login'
          ? await api.login(email, password)
          : await api.register({
              email,
              password,
              fullName,
              phone: phone.trim() || null,
            });
      onAuthenticated(data);
    } catch (err) {
      setError(err.message || 'Authentication failed');
    } finally {
      setLoading(false);
    }
  }

  return (
    <div className="card">
      <div className="card-header">
        <h3>{mode === 'login' ? 'Login' : 'Create Account'}</h3>
        <button
          type="button"
          className="btn-secondary"
          onClick={() => {
            setError('');
            setMode(mode === 'login' ? 'register' : 'login');
          }}
        >
          {mode === 'login' ? 'Need an account?' : 'Back to Login'}
        </button>
      </div>

      {error && <div className="alert alert-error">{error}</div>}

      <form onSubmit={handleSubmit}>
        {mode === 'register' && (
          <>
            <div className="field">
              <label htmlFor="auth-fullname">Full Name</label>
              <input
                id="auth-fullname"
                type="text"
                required
                value={fullName}
                onChange={(e) => setFullName(e.target.value)}
                placeholder="Alice Kumar"
              />
            </div>
            <div className="field">
              <label htmlFor="auth-phone">Phone (optional)</label>
              <input
                id="auth-phone"
                type="text"
                value={phone}
                onChange={(e) => setPhone(e.target.value)}
                placeholder="+919876543210"
              />
            </div>
          </>
        )}

        <div className="field">
          <label htmlFor="auth-email">Email</label>
          <input
            id="auth-email"
            type="email"
            required
            value={email}
            onChange={(e) => setEmail(e.target.value)}
            placeholder="loaduser1@perf.local"
          />
        </div>

        <div className="field">
          <label htmlFor="auth-password">Password</label>
          <input
            id="auth-password"
            type="password"
            required
            minLength={mode === 'register' ? 8 : 1}
            value={password}
            onChange={(e) => setPassword(e.target.value)}
            placeholder="********"
          />
        </div>

        <button type="submit" className="btn-primary" disabled={loading} style={{ width: '100%' }}>
          {loading ? 'Please wait...' : mode === 'login' ? 'Login' : 'Register & Login'}
        </button>
      </form>
    </div>
  );
}
