export function resolveServiceUrl(path: string, baseUrl: string, pageOrigin?: string): URL {
  const base = baseUrl.trim() || pageOrigin || globalThis.location?.origin
  if (!base) {
    throw new Error('Service base URL is required')
  }
  return new URL(path, base)
}
