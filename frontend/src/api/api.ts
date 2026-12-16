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
  timeout: 90000,
});

// Automatically inject JWT token into all requests EXCEPT auth endpoints
api.interceptors.request.use((config) => {
  // Let the browser set multipart/form-data with boundary for FormData payloads
  if (config.data instanceof FormData && config.headers) {
    if (typeof config.headers.delete === 'function') {
      config.headers.delete('Content-Type');
    } else {
      delete config.headers['Content-Type'];
    }
  }

  // Do not attach token to authentication endpoints
  if (config.url && config.url.includes('/auth/')) {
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

let wakePromise: Promise<boolean> | null = null;
let lastPingOkAt = 0;

// Deduplicated wake-up check for Render free-tier cold starts
export const ensureServerAwake = async (maxWaitMs: number = 65000): Promise<boolean> => {
  if (wakePromise) return wakePromise;

  wakePromise = (async () => {
    const start = Date.now();
    while (Date.now() - start < maxWaitMs) {
      try {
        await axios.get(`${getBaseUrl()}/auth/ping`, { timeout: 10000 });
        lastPingOkAt = Date.now();
        return true;
      } catch {
        if (Date.now() - start >= maxWaitMs) {
          return false;
        }
        await new Promise((resolve) => setTimeout(resolve, 3000));
      }
    }
    return false;
  })().finally(() => {
    wakePromise = null;
  });

  return wakePromise;
};

// Auto-retry after waking up cloud server on cold-start network timeouts or gateway errors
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

    // Retry on network errors (including CORS-less 502/503 during Render boot) or 502/503/504
    const isColdStartError = !error.response || [502, 503, 504].includes(error.response?.status);
    const retryCount = config._retryCount || 0;
    if (isColdStartError && retryCount < 2) {
      config._retryCount = retryCount + 1;
      await ensureServerAwake(65000);
      return api(config);
    }
    return Promise.reject(error);
  }
);

// Background silent ping to wake up cloud server (Render free tier cold start mitigation)
export const prewarmServer = async () => {
  // Skip if server responded recently (within 60s)
  if (Date.now() - lastPingOkAt < 60000) {
    return;
  }
  try {
    await ensureServerAwake(45000);
  } catch {
    // Silent fail; main requests will handle errors if any
  }
};

export default api;

