export type PublicAuthPath = 'verify' | 'forgot' | 'reset'

export function publicAuthPath(pathname: string): PublicAuthPath | null {
  if (pathname === '/verify') {
    return 'verify'
  }
  if (pathname === '/forgot-password') {
    return 'forgot'
  }
  if (pathname === '/reset') {
    return 'reset'
  }
  return null
}
