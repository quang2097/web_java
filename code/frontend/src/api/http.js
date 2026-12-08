import { useAuthStore } from '../stores/auth';

const PUBLIC_AUTH_PATHS = [
  '/api/auth/login',
  '/api/auth/refresh',
  '/api/auth/password-requests',
  '/api/auth/password-otp/send',
  '/api/auth/password-otp/verify',
];

function isPublicAuthPath(path) {
  return PUBLIC_AUTH_PATHS.some((p) => path.startsWith(p));
}

export async function apiFetch(path, options = {}, _retried = false) {
  const auth = useAuthStore();
  const headers = new Headers(options.headers || {});
  if (auth.accessToken && !isPublicAuthPath(path)) {
    headers.set('Authorization', `Bearer ${auth.accessToken}`);
  }
  const isFormData = options.body instanceof FormData;
  if (options.body && !isFormData && !headers.has('Content-Type')) {
    headers.set('Content-Type', 'application/json');
  }

  const res = await fetch(path, {
    ...options,
    credentials: 'same-origin',
    headers,
    body:
      options.body && !isFormData && typeof options.body !== 'string'
        ? JSON.stringify(options.body)
        : options.body,
  });

  if (res.status === 204) return null;

  let payload = null;
  const contentType = res.headers.get('content-type') || '';
  if (contentType.includes('application/json')) {
    payload = await res.json().catch(() => null);
  }

  if (!res.ok) {
    if (
      res.status === 401 &&
      !_retried &&
      !isPublicAuthPath(path) &&
      !path.startsWith('/api/auth/unlock-pin')
    ) {
      const refreshed = await auth.refreshSession();
      if (refreshed) {
        return apiFetch(path, options, true);
      }
      auth.clearSession('Phiên ca trực đã hết hạn. Vui lòng đăng nhập lại.');
    }
    const err = new Error(payload?.message || `Yêu cầu thất bại (HTTP ${res.status}).`);
    err.status = res.status;
    err.payload = payload;
    throw err;
  }
  return payload;
}

export async function apiDownload(path, fallbackFilename = 'export.csv') {
  const auth = useAuthStore();
  const headers = new Headers();
  if (auth.accessToken) {
    headers.set('Authorization', `Bearer ${auth.accessToken}`);
  }
  let res = await fetch(path, { method: 'GET', headers, credentials: 'same-origin' });
  if (res.status === 401) {
    const refreshed = await auth.refreshSession();
    if (refreshed) {
      headers.set('Authorization', `Bearer ${auth.accessToken}`);
      res = await fetch(path, { method: 'GET', headers, credentials: 'same-origin' });
    }
  }
  if (!res.ok) {
    throw new Error(`Không tải được tệp báo cáo (HTTP ${res.status}).`);
  }
  const blob = await res.blob();
  const disp = res.headers.get('content-disposition') || '';
  const match = disp.match(/filename="?([^";]+)"?/i);
  const filename = match ? match[1] : fallbackFilename;
  const url = URL.createObjectURL(blob);
  const link = document.createElement('a');
  link.href = url;
  link.download = filename;
  document.body.appendChild(link);
  link.click();
  link.remove();
  setTimeout(() => URL.revokeObjectURL(url), 2000);
}

export function formatVnd(value) {
  const num = Math.round(Number(value || 0));
  return `${new Intl.NumberFormat('vi-VN').format(num)}\u00A0₫`;
}

export function formatDateTime(iso) {
  if (!iso) return '--';
  const d = new Date(iso);
  if (Number.isNaN(d.getTime())) return String(iso);
  return d.toLocaleString('vi-VN');
}

export function isImeComposing(event) {
  return Boolean(event?.isComposing || event?.keyCode === 229);
}
