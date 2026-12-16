import React, { useState, useEffect, useLayoutEffect, useRef } from 'react';
import { GoogleLogin, useGoogleOAuth } from '@react-oauth/google';
import api, { prewarmServer } from '../../api/api';
import './LoginPage.css';
import logo from '../../assets/logo.png';

interface LoginPageProps {
  onToggle: () => void;
  onLogin: (user: any) => void;
  onForgotPassword: () => void;
  onAdminTrigger: () => void;
}

const LoginPage: React.FC<LoginPageProps> = ({ onToggle, onLogin, onForgotPassword, onAdminTrigger }) => {
  const { clientId: googleClientId, scriptLoadedSuccessfully } = useGoogleOAuth();
  const [showPassword, setShowPassword] = useState(false);
  const [email, setEmail] = useState('');
  const [password, setPassword] = useState('');
  const [error, setError] = useState<string | null>(null);
  const [isLoading, setIsLoading] = useState(false);
  const [isWakingServer, setIsWakingServer] = useState(false);

  useEffect(() => {
    prewarmServer();
  }, []);

  useEffect(() => {
    let timer: number;
    if (isLoading) {
      timer = window.setTimeout(() => {
        setIsWakingServer(true);
      }, 1500);
    } else {
      setIsWakingServer(false);
    }
    return () => window.clearTimeout(timer);
  }, [isLoading]);

  const socialAuthRef = useRef<HTMLDivElement>(null);
  const [socialWidth, setSocialWidth] = useState<number | null>(null);

  // Secret Admin Page Trigger: press 'a' 5 times (outside inputs)
  useEffect(() => {
    let count = 0;
    let timer: number;

    const handleKeyDown = (e: KeyboardEvent) => {
      const activeEl = document.activeElement;
      if (activeEl && (activeEl.tagName === 'INPUT' || activeEl.tagName === 'TEXTAREA' || activeEl.getAttribute('contenteditable') === 'true')) {
        return;
      }

      if (e.key && e.key.toLowerCase() === 'a') {
        count++;
        window.clearTimeout(timer);
        if (count === 5) {
          count = 0;
          onAdminTrigger();
        } else {
          timer = window.setTimeout(() => {
            count = 0;
          }, 2000);
        }
      } else {
        count = 0;
      }
    };

    window.addEventListener('keydown', handleKeyDown);
    return () => {
      window.removeEventListener('keydown', handleKeyDown);
      window.clearTimeout(timer);
    };
  }, [onAdminTrigger]);

  useLayoutEffect(() => {
    const el = socialAuthRef.current;
    if (!el) return;
    const width = el.getBoundingClientRect().width;
    const clamped = width > 0 ? Math.max(200, Math.min(400, Math.floor(width))) : 320;
    setSocialWidth(clamped);
  }, []);

  const getErrorMessage = (err: any, defaultMsg: string): string => {
    if (!err.response) {
      return "Network error. Please check your connection and ensure backend server is running.";
    }
    const data = err.response.data;
    if (typeof data === 'string' && data.trim()) {
      return data;
    }
    if (data && typeof data === 'object') {
      if (data.validationErrors && typeof data.validationErrors === 'object') {
        const valErrors = Object.values(data.validationErrors).filter((v: any) => typeof v === 'string' && v.trim());
        if (valErrors.length > 0) {
          return valErrors.join('. ');
        }
      }
      if (typeof data.message === 'string' && data.message.trim()) {
        return data.message;
      }
      if (typeof data.error === 'string' && data.error.trim() && data.error !== 'Bad Request' && data.error !== 'Unauthorized') {
        return data.error;
      }
      const values = Object.values(data).filter(v => typeof v === 'string' && (v as string).trim() && v !== 'Bad Request' && v !== 'Unauthorized');
      if (values.length > 0) {
        return values[0] as string;
      }
    }
    return defaultMsg;
  };

  const handleGoogleSuccess = async (credentialResponse: any) => {
    setError(null);
    setIsLoading(true);
    try {
      const response = await api.post('/auth/google', {
        idToken: credentialResponse.credential
      });
      sessionStorage.setItem('currentUser', JSON.stringify(response.data));
      onLogin(response.data);
    } catch (err: any) {
      sessionStorage.removeItem('currentUser');
      setError(getErrorMessage(err, "Google authentication failed. Please try again."));
    } finally {
      setIsLoading(false);
    }
  };

  const handleGoogleError = () => {
    setError("Google Sign-In failed.");
  };

  const handleLogin = async (e: React.FormEvent) => {
    e.preventDefault();
    setError(null);
    setIsLoading(true);

    try {
      const response = await api.post('/auth/login', {
        email: email.trim(),
        password
      });
      // Synchronously store user session before invoking onLogin callback
      sessionStorage.setItem('currentUser', JSON.stringify(response.data));
      onLogin(response.data);
    } catch (err: any) {
      sessionStorage.removeItem('currentUser');
      setError(getErrorMessage(err, "Invalid email or password. Please try again."));
    } finally {
      setIsLoading(false);
    }
  };

  return (
    <div className="auth-wrapper">
      <div className="auth-side-brand">
        <div className="brand-content">
          <img src={logo} alt="Logo" className="brand-logo" />
          <h1>Secure Your World</h1>
          <p>TN Automation provides cutting-edge surveillance solutions for homes and businesses. Log in to manage your security ecosystem.</p>
          
          <div className="brand-features">
            <div className="feature-item">
              <div className="feature-icon">
                <svg viewBox="0 0 24 24" width="20" fill="none" stroke="currentColor" strokeWidth="2"><path d="M12 22s8-4 8-10V5l-8-3-8 3v7c0 6 8 10 8 10z"/></svg>
              </div>
              <span>Bank-grade Encryption</span>
            </div>
            <div className="feature-item">
              <div className="feature-icon">
                <svg viewBox="0 0 24 24" width="20" fill="none" stroke="currentColor" strokeWidth="2"><circle cx="12" cy="12" r="10"/><path d="M12 8v4l3 3"/></svg>
              </div>
              <span>24/7 Real-time Monitoring</span>
            </div>
          </div>
        </div>
        <div className="brand-bg-overlay"></div>
      </div>

      <div className="auth-side-form">
        <div className="form-container-inner">
          <header className="form-header">
            <h2>Welcome Back</h2>
            <p>Enter your credentials to access your account</p>
          </header>

          <form className="auth-form" onSubmit={handleLogin}>
            {error && <div className="error-message" style={{ color: 'red', marginBottom: '1rem', padding: '0.5rem', backgroundColor: '#fee' }}>{error}</div>}
            
            <div className="input-group">
              <label htmlFor="email">Email Address</label>
              <div className="input-with-icon">
                <svg viewBox="0 0 24 24" width="18" fill="none" stroke="currentColor" strokeWidth="2"><path d="M4 4h16c1.1 0 2 .9 2 2v12c0 1.1-.9 2-2 2H4c-1.1 0-2-.9-2-2V6c0-1.1.9-2 2-2z"/><polyline points="22,6 12,13 2,6"/></svg>
                <input 
                  type="email" 
                  id="email" 
                  placeholder="name@company.com" 
                  value={email}
                  onChange={(e) => setEmail(e.target.value)}
                  required 
                />
              </div>
            </div>

            <div className="input-group">
              <div className="label-row">
                <label htmlFor="password">Password</label>
                <a 
                  href="#" 
                  className="forgot-link"
                  onClick={(e) => {
                    e.preventDefault();
                    onForgotPassword();
                  }}
                >
                  Forgot password?
                </a>
              </div>
              <div className="input-with-icon password-input">
                <svg viewBox="0 0 24 24" width="18" fill="none" stroke="currentColor" strokeWidth="2"><rect x="3" y="11" width="18" height="11" rx="2" ry="2"/><path d="M7 11V7a5 5 0 0 1 10 0v4"/></svg>
                <input 
                  type={showPassword ? 'text' : 'password'} 
                  id="password" 
                  placeholder="••••••••" 
                  value={password}
                  onChange={(e) => setPassword(e.target.value)}
                  required 
                />
                <button 
                  type="button" 
                  className="password-toggle-btn"
                  onClick={() => setShowPassword(!showPassword)}
                  aria-label={showPassword ? "Hide password" : "Show password"}
                >
                  {showPassword ? (
                    <svg viewBox="0 0 24 24" width="18" fill="none" stroke="currentColor" strokeWidth="2">
                      <path d="M17.94 17.94A10.07 10.07 0 0 1 12 20c-7 0-11-8-11-8a18.45 18.45 0 0 1 5.06-5.94M9.9 4.24A9.12 9.12 0 0 1 12 4c7 0 11 8 11 8a18.5 18.5 0 0 1-2.16 3.19m-6.72-1.07a3 3 0 1 1-4.24-4.24"/>
                      <line x1="1" y1="1" x2="23" y2="23"/>
                    </svg>
                  ) : (
                    <svg viewBox="0 0 24 24" width="18" fill="none" stroke="currentColor" strokeWidth="2">
                      <path d="M1 12s4-8 11-8 11 8 11 8-4 8-11 8-11-8-11-8z"/>
                      <circle cx="12" cy="12" r="3"/>
                    </svg>
                  )}
                </button>
              </div>
            </div>

            <button type="submit" className="auth-submit-btn" disabled={isLoading}>
              {isLoading ? (isWakingServer ? 'Connecting to Server...' : 'Signing In...') : 'Sign In'}
              {!isLoading && <svg viewBox="0 0 24 24" width="18" fill="none" stroke="currentColor" strokeWidth="2"><line x1="5" y1="12" x2="19" y2="12"/><polyline points="12 5 19 12 12 19"/></svg>}
            </button>

            <div ref={socialAuthRef} style={{ width: '100%' }} />
            <div 
              className="social-auth" 
              style={{ display: 'flex', justifyContent: 'center', width: '100%', marginTop: '1.25rem', colorScheme: 'light', minHeight: '44px', alignItems: 'center' }}
            >
              {googleClientId && scriptLoadedSuccessfully && socialWidth ? (
                <GoogleLogin
                  onSuccess={handleGoogleSuccess}
                  onError={handleGoogleError}
                  theme="filled_black"
                  text="continue_with"
                  size="large"
                  width={String(socialWidth)}
                />
              ) : (
                <div
                  className="google-loading-placeholder"
                  style={{
                    width: socialWidth ? `${socialWidth}px` : '100%',
                    maxWidth: '400px',
                    height: '40px',
                    borderRadius: '4px',
                    backgroundColor: '#f1f5f9',
                    color: '#64748b',
                    display: 'flex',
                    alignItems: 'center',
                    justifyContent: 'center',
                    fontSize: '0.875rem',
                    fontWeight: 500,
                    border: '1px solid #e2e8f0'
                  }}
                >
                  {googleClientId ? 'Loading Google Sign-In...' : 'Preparing Google Sign-In...'}
                </div>
              )}
            </div>
          </form>

          <footer className="auth-footer">
            <p>Don't have an account? <a onClick={onToggle} style={{ cursor: 'pointer' }}>Create one for free</a></p>
          </footer>
        </div>
      </div>
    </div>
  );
};

export default LoginPage;
