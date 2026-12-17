import { describe, expect, it } from 'vitest'
import { isTokenExpired, jwtExp } from './jwt'

/** 构造一个形态合法（header.payload.signature）的 JWT；payload 由调用方决定。 */
function tokenWith(payload: unknown): string {
  const b64 = btoa(JSON.stringify(payload))
    .replace(/\+/g, '-')
    .replace(/\//g, '_')
    .replace(/=+$/, '')
  return `header.${b64}.signature`
}

const nowSec = () => Math.floor(Date.now() / 1000)

describe('jwtExp', () => {
  it('解析 base64url 载荷里的 exp（秒级）', () => {
    const exp = nowSec() + 3600
    expect(jwtExp(tokenWith({ sub: 'admin', exp }))).toBe(exp)
  })

  it('分段缺失、非 JSON、exp 非数字一律返回 null', () => {
    expect(jwtExp('')).toBeNull()
    expect(jwtExp('nodots')).toBeNull()
    expect(jwtExp('header..signature')).toBeNull()
    expect(jwtExp('header.bm90LWpzb24.signature')).toBeNull()
    expect(jwtExp(tokenWith({ sub: 'admin' }))).toBeNull()
    expect(jwtExp(tokenWith({ exp: '3600' }))).toBeNull()
  })
})

describe('isTokenExpired', () => {
  it('空令牌视为过期', () => {
    expect(isTokenExpired(null)).toBe(true)
    expect(isTokenExpired(undefined)).toBe(true)
    expect(isTokenExpired('')).toBe(true)
  })

  it('按 exp 判断有效期', () => {
    expect(isTokenExpired(tokenWith({ exp: nowSec() + 3600 }))).toBe(false)
    expect(isTokenExpired(tokenWith({ exp: nowSec() - 1 }))).toBe(true)
  })

  it('skewSeconds 提前判定即将过期的令牌', () => {
    const token = tokenWith({ exp: nowSec() + 30 })
    expect(isTokenExpired(token)).toBe(false)
    expect(isTokenExpired(token, 60)).toBe(true)
  })

  it('exp 解不出时保守放行，交给后端 401 兜底', () => {
    expect(isTokenExpired('garbage')).toBe(false)
  })
})
