/**
 * 幂等键（M90）：把「一次用户意图」固定成同一个键。
 *
 * <p>连点按钮、请求超时后重试用的是同一个 scope，因此拿到同一个键——后端只会真正执行一次，
 * 第二次要么被回放成同一份结果，要么返回 409 让人等。意图完成后调用
 * {@link releaseIdempotencyKey} 作废，下次操作才是新键（否则会被当成重复提交）。
 *
 * <p>键只在浏览器本地持有，不落 localStorage：刷新页面等于重新开始，符合「一次意图」的语义。
 */

/** 一个意图最多占用键多久：超过就换新键，避免用户半小时后再点被回放成旧结果 */
const KEY_TTL_MS = 10 * 60 * 1000

const holders = new Map<string, { key: string; at: number }>()

function fallbackUuid(): string {
  const cryptoObj = globalThis.crypto as Crypto | undefined
  const bytes = new Uint8Array(16)
  if (cryptoObj && typeof cryptoObj.getRandomValues === 'function') {
    cryptoObj.getRandomValues(bytes)
  } else {
    for (let i = 0; i < bytes.length; i += 1) bytes[i] = Math.floor(Math.random() * 256)
  }
  const hex = Array.from(bytes, b => b.toString(16).padStart(2, '0')).join('')
  return `${hex.slice(0, 8)}-${hex.slice(8, 12)}-${hex.slice(12, 16)}-${hex.slice(16, 20)}-${hex.slice(20, 32)}`
}

/** 生成一个合法的幂等键（16–64 位、[A-Za-z0-9_-]，与后端校验一致） */
export function newIdempotencyKey(): string {
  const cryptoObj = globalThis.crypto as Crypto | undefined
  if (cryptoObj && typeof cryptoObj.randomUUID === 'function') return cryptoObj.randomUUID()
  return fallbackUuid()
}

/** 取该意图的键：没有或已过期就新建，之后一直复用 */
export function idempotencyKey(scope: string): string {
  const now = Date.now()
  const held = holders.get(scope)
  if (held && now - held.at < KEY_TTL_MS) return held.key
  const key = newIdempotencyKey()
  holders.set(scope, { key, at: now })
  return key
}

/** 意图结束（成功或确定失败）后作废键，下次点击才是新的一次操作 */
export function releaseIdempotencyKey(scope: string): void {
  holders.delete(scope)
}

/** 仅供测试与登出清理 */
export function resetIdempotencyKeys(): void {
  holders.clear()
}

/** 写请求的请求头：`postIdempotent` 用的就是它 */
export function idempotencyHeaders(scope: string): Record<string, string> {
  return { 'Idempotency-Key': idempotencyKey(scope) }
}
