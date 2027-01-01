import { describe, expect, it, beforeEach } from 'vitest'
import {
  idempotencyHeaders,
  idempotencyKey,
  newIdempotencyKey,
  releaseIdempotencyKey,
  resetIdempotencyKeys,
} from './idempotency'

const LEGAL = /^[A-Za-z0-9_-]{16,64}$/

describe('idempotency', () => {
  beforeEach(() => resetIdempotencyKeys())

  it('生成合法键：16–64 位且只用 [A-Za-z0-9_-]', () => {
    for (let i = 0; i < 20; i += 1) {
      expect(newIdempotencyKey()).toMatch(LEGAL)
    }
  })

  it('每次新键都不同', () => {
    const keys = new Set(Array.from({ length: 20 }, () => newIdempotencyKey()))
    expect(keys.size).toBe(20)
  })

  it('同 scope 复用同一个键：连点两次共用一个意图', () => {
    const first = idempotencyKey('order:checkout')
    expect(idempotencyKey('order:checkout')).toBe(first)
    expect(idempotencyHeaders('order:checkout')['Idempotency-Key']).toBe(first)
  })

  it('不同 scope 互不影响', () => {
    expect(idempotencyKey('pay:1')).not.toBe(idempotencyKey('refund:1'))
  })

  it('释放后同一 scope 换新键：上一次意图已结束', () => {
    const first = idempotencyKey('pay:1')
    releaseIdempotencyKey('pay:1')
    expect(idempotencyKey('pay:1')).not.toBe(first)
  })

  it('释放不存在的 scope 不报错', () => {
    expect(() => releaseIdempotencyKey('nope')).not.toThrow()
  })

  it('超过有效期自动换键（避免旧意图被长期回放）', () => {
    const first = idempotencyKey('order:checkout')
    const realNow = Date.now
    try {
      Date.now = () => realNow() + 11 * 60 * 1000
      expect(idempotencyKey('order:checkout')).not.toBe(first)
    } finally {
      Date.now = realNow
    }
  })

  it('没有 crypto.randomUUID 时兜底仍生成合法键', () => {
    const original = globalThis.crypto
    const fake = { getRandomValues: (arr: Uint8Array) => arr.fill(7) } as unknown as Crypto
    Object.defineProperty(globalThis, 'crypto', { value: fake, configurable: true })
    try {
      expect(newIdempotencyKey()).toMatch(LEGAL)
    } finally {
      Object.defineProperty(globalThis, 'crypto', { value: original, configurable: true })
    }
  })
})
