import { useEffect, useState, type ReactNode } from 'react';
import { GoogleOAuthProvider } from '@react-oauth/google';
import { ModalProvider } from './ModalContext.tsx';
import api from '../api/api.ts';

const envGoogleClientId = (import.meta.env.VITE_GOOGLE_CLIENT_ID || '').trim();

export function RootProviders({ children }: { children: ReactNode }) {
  const [clientId, setClientId] = useState<string>(() => {
    if (envGoogleClientId) return envGoogleClientId;
    try {
      return localStorage.getItem('googleClientId') || '';
    } catch {
      return '';
    }
  });

  useEffect(() => {
    if (envGoogleClientId) return;
    let active = true;

    const loadOAuthConfig = () => {
      api.get('/auth/oauth-config', { timeout: 15000 })
        .then((res) => {
          const fetched = typeof res.data?.googleClientId === 'string' ? res.data.googleClientId.trim() : '';
          if (active && fetched) {
            setClientId(fetched);
            try {
              localStorage.setItem('googleClientId', fetched);
            } catch {
              // Ignore storage errors
            }
          }
        })
        .catch(() => {
          // Will retry once server:awake fires
        });
    };

    loadOAuthConfig();
    const handleAwake = () => {
      if (!clientId) {
        loadOAuthConfig();
      }
    };
    window.addEventListener('server:awake', handleAwake);
    return () => {
      active = false;
      window.removeEventListener('server:awake', handleAwake);
    };
  }, [clientId]);

  return (
    <GoogleOAuthProvider clientId={clientId}>
      <ModalProvider>
        {children}
      </ModalProvider>
    </GoogleOAuthProvider>
  );
}
