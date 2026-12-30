import axios from 'axios';

const TOKEN_KEY = 'edugraph.token';

/**
 * Sends the stored token, if any, with every API call. Without one the app runs in demo mode
 * as before. The token identifies the user, so a conflicting demo X-User-Id is dropped.
 */
export function installAuthToken() {
  axios.interceptors.request.use((config) => {
    const token = localStorage.getItem(TOKEN_KEY);
    if (token) {
      config.headers.set('Authorization', `Bearer ${token}`);
      config.headers.delete('X-User-Id');
    }
    return config;
  });
}

/** Whether the token decides who the user is. */
export const hasToken = () => Boolean(localStorage.getItem(TOKEN_KEY));
