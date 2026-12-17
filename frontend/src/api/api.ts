import axios from "axios";

const getBaseUrl = () => {
  const raw = (import.meta.env.VITE_API_URL || 'http://localhost:8080').trim().replace(/\/+$/, '');
  return raw.endsWith('/api') ? raw : `${raw}/api`;
};

const api = axios.create({
  baseURL: getBaseUrl(),
  headers: {
    "Content-Type": "application/json",
  },
  timeout: 25000,
});

// Track server wake status for Render free-tier cold starts
let wakePromise: Promise<boolean> | null = null;
let lastPingOkAt = 0;

// Deduplicated wake-up check using fast 8s /auth/ping probes (avoids Cloudflare/mobile 90s request timeouts)
export const ensureServerAwake = async (maxWaitMs: number = 110000): Promise<boolean> => {
  if (Date.now() - lastPingOkAt < 120000) {
    return true;
  }
  if (wakePromise) return wakePromise;

  wakePromise = (async () => {
    const start = Date.now();
    while (Date.now() - start < maxWaitMs) {
      try {
        await axios.get(`${getBaseUrl()}/auth/ping`, { timeout: 8000 });
        lastPingOkAt = Date.now();
        window.dispatchEvent(new Event('server:awake'));
        return true;
      } catch {
        if (Date.now() - start >= maxWaitMs) {
          return false;
        }
        await new Promise((resolve) => setTimeout(resolve, 2500));
      }
    }
    return false;
  })().finally(() => {
    wakePromise = null;
  });

  return wakePromise;
};

// Automatically inject JWT token into all requests EXCEPT auth endpoints
api.interceptors.request.use(async (config) => {
  // Let the browser set multipart/form-data with boundary for FormData payloads
  if (config.data instanceof FormData && config.headers) {
    if (typeof config.headers.delete === 'function') {
      config.headers.delete('Content-Type');
    } else {
      delete config.headers['Content-Type'];
    }
  }

  // If server may be asleep (>3 min since last success), wake via fast /auth/ping probes first
  // so login/register/product requests don't hang for 90s and get dropped by Cloudflare or mobile browsers.
  const url = config.url || '';
  const needsWakeCheck =
    Date.now() - lastPingOkAt > 180000 &&
    !url.includes('/auth/ping') &&
    (url.includes('/auth/') || url.includes('/user/products'));
  if (needsWakeCheck) {
    await ensureServerAwake(110000);
  }

  // Do not attach token to authentication endpoints
  if (url.includes('/auth/')) {
    if (config.headers) {
      if (typeof config.headers.delete === 'function') {
        config.headers.delete('Authorization');
        config.headers.delete('authorization');
      } else {
        delete config.headers['Authorization'];
        delete config.headers['authorization'];
      }
    }
    return config;
  }

  const savedUser = sessionStorage.getItem('currentUser');
  if (savedUser) {
    try {
      const user = JSON.parse(savedUser);
      if (user && user.token) {
        if (typeof config.headers.set === 'function') {
          config.headers.set('Authorization', `Bearer ${user.token}`);
        } else {
          config.headers['Authorization'] = `Bearer ${user.token}`;
        }
      }
    } catch {
      // Ignore parse error
    }
  }
  return config;
}, (error) => Promise.reject(error));

// Auto-retry once after waking up cloud server on cold-start network timeouts or gateway errors
api.interceptors.response.use(
  (response) => {
    lastPingOkAt = Date.now();
    return response;
  },
  async (error) => {
    const isAuthEndpoint = error.config?.url && error.config.url.includes('/auth/');
    
    // If token is invalid or expired (401) on non-auth requests, clean up stale session
    if (!isAuthEndpoint && error.response && error.response.status === 401) {
      sessionStorage.removeItem('currentUser');
      sessionStorage.removeItem('isAdminLoggedIn');
      window.dispatchEvent(new Event('auth:unauthorized'));
    }

    const config = error.config as (typeof error.config & { _retryCount?: number }) | undefined;
    if (!config) {
      return Promise.reject(error);
    }

    // Do NOT retry for client-side errors (400-499) to present instant feedback
    if (error.response && error.response.status >= 400 && error.response.status < 500) {
      return Promise.reject(error);
    }

    // Retry once on network errors (including CORS-less 502/503 during Render boot) or 502/503/504
    const isColdStartError = !error.response || [502, 503, 504].includes(error.response?.status);
    const retryCount = config._retryCount || 0;
    if (isColdStartError && retryCount < 1) {
      config._retryCount = retryCount + 1;
      lastPingOkAt = 0;
      await ensureServerAwake(110000);
      return api(config);
    }
    return Promise.reject(error);
  }
);

// Background silent ping to wake up cloud server (Render free tier cold start mitigation)
export const prewarmServer = async () => {
  if (Date.now() - lastPingOkAt < 120000) {
    return;
  }
  try {
    await ensureServerAwake(110000);
  } catch {
    // Silent fail; main requests will handle errors if any
  }
};

export default api;

