/** 读取 JWT 的 exp（秒级时间戳）；分段缺失、解码失败或 exp 非数字一律返回 null。 */
export function jwtExp(token: string): number | null {
  if (!token) return null
  try {
    const seg = token.split('.')[1]
    if (!seg) return null
    const b64 = seg.replace(/-/g, '+').replace(/_/g, '/')
    const payload = JSON.parse(atob(b64 + '='.repeat((4 - (b64.length % 4)) % 4)))
    return typeof payload.exp === 'number' ? payload.exp : null
  } catch {
    return null
  }
}

/**
 * 令牌是否过期。空令牌视为过期；exp 解不出时按「未过期」放行，交给后端 401 兜底
 * （与改造前的拦截器行为一致，避免解析失败就误踢用户）。
 */
export function isTokenExpired(token: string | null | undefined, skewSeconds = 0): boolean {
  if (!token) return true
  const exp = jwtExp(token)
  if (exp === null) return false
  return exp * 1000 <= Date.now() + skewSeconds * 1000
}
