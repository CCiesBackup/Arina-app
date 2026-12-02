export class ApiError extends Error {
  constructor(readonly status: number, message: string) {
    super(message);
  }
}

export async function api<T>(path: string, method = 'GET', body?: unknown, signal?: AbortSignal): Promise<T> {
  const headers: Record<string, string> = {};
  if (method !== 'GET') headers['X-Study-Request'] = '1';
  if (body !== undefined) headers['Content-Type'] = 'application/json';
  const preflight = path.includes('/videos/validate') || path.endsWith('/sessions') || method === 'PATCH';
  const response = await fetch(path, {
    method, headers, signal: signal ?? AbortSignal.timeout(preflight ? 180_000 : 25_000), cache: 'no-store', credentials: 'same-origin',
    body: body === undefined ? undefined : JSON.stringify(body),
  });
  if (!response.ok) {
    const payload: { message?: string } = await response.json().catch(() => ({}));
    throw new ApiError(response.status, payload.message || 'Die Anfrage ist fehlgeschlagen. Bitte versuchen Sie es erneut.');
  }
  if (response.status === 204 || !response.headers.get('Content-Type')?.includes('json')) return undefined as T;
  return response.json() as Promise<T>;
}

export function message(error: unknown): string {
  return error instanceof ApiError ? error.message : 'Die Verbindung ist unterbrochen. Bitte versuchen Sie es erneut.';
}
