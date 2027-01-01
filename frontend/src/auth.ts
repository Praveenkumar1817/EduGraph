import axios from 'axios';

export const LOCAL_LEARNER_ID = 'default-user';
export const LOCAL_LEARNER_NAME = 'Default Student';

const LEARNER_SCOPED_PREFIXES = [
  '/api/learning',
  '/api/concepts',
  '/api/intelligence',
  '/api/interview',
  '/api/placement',
];

/** Headers for all student/learner-scoped requests on this single-learner local instance. */
export function learnerHeaders(_userId: string = LOCAL_LEARNER_ID): Record<string, string> {
  return { 'X-User-Id': LOCAL_LEARNER_ID };
}

/** Headers for isolated local Faculty OBE Governance Portal requests. */
export function facultyHeaders(): Record<string, string> {
  return { 'X-User-Id': LOCAL_LEARNER_ID, 'X-User-Role': 'FACULTY' };
}

function normalizedPath(url?: string): string {
  if (!url) return '';
  try {
    return url.startsWith('http://') || url.startsWith('https://') ? new URL(url).pathname : url;
  } catch {
    return url;
  }
}

export function isFacultyUrl(url?: string): boolean {
  return normalizedPath(url).startsWith('/api/governance');
}

export function isLearnerScopedUrl(url?: string): boolean {
  const path = normalizedPath(url);
  return LEARNER_SCOPED_PREFIXES.some((prefix) => path.startsWith(prefix));
}

let reqInterceptorId: number | null = null;

/**
 * Configures Axios for single-student local execution without login or token exchange.
 * Populates missing X-User-Id headers with the local learner profile on learner-scoped APIs
 * while leaving /api/governance/** under explicit faculty role headers.
 */
export function installLocalIdentity() {
  if (reqInterceptorId !== null) axios.interceptors.request.eject(reqInterceptorId);

  reqInterceptorId = axios.interceptors.request.use((config) => {
    if (!isFacultyUrl(config.url) && isLearnerScopedUrl(config.url)) {
      if (!config.headers.get('X-User-Id')) {
        config.headers.set('X-User-Id', LOCAL_LEARNER_ID);
      }
    }
    return config;
  });
}
