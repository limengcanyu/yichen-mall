import { computed, ref } from 'vue'
import { api } from '../api'

export interface CartLine {
  skuId: number
  spuId: number
  skuName: string
  spuName?: string
  mainImage?: string
  price: number
  stock: number
  quantity: number
  subtotal: number
  selected?: boolean
}

const lines = ref<CartLine[]>([])
const selected = ref<Set<number>>(new Set())

export const cartCount = computed(() => lines.value.reduce((n, l) => n + l.quantity, 0))
export const cartLines = computed(() => lines.value)
export const selectedLines = computed(() => lines.value.filter(l => selected.value.has(l.skuId)))
export const selectedTotal = computed(() =>
  selectedLines.value.reduce((sum, l) => sum + Number(l.subtotal), 0),
)
export const isAllSelected = computed(
  () => lines.value.length > 0 && selected.value.size === lines.value.length,
)

export async function loadCart(): Promise<void> {
  try {
    const data: any = await api.get('/cart')
    lines.value = (data || []).map((l: any) => ({ ...l, selected: selected.value.has(l.skuId) }))
    // 新加入的商品默认选中
    lines.value.forEach(l => {
      if (!selected.value.size || selected.value.has(l.skuId)) return
    })
    if (selected.value.size === 0) {
      lines.value.forEach(l => selected.value.add(l.skuId))
    }
  } catch {
    lines.value = []
  }
}

export async function addToCart(skuId: number, quantity = 1): Promise<void> {
  await api.post('/cart/items', { skuId, quantity })
  selected.value.add(skuId)
  await loadCart()
}

export async function updateQuantity(skuId: number, quantity: number): Promise<void> {
  await api.put('/cart/items', { skuId, quantity })
  await loadCart()
}

export async function removeLine(skuId: number): Promise<void> {
  await api.delete(`/cart/items/${skuId}`)
  selected.value.delete(skuId)
  await loadCart()
}

export async function clearCart(): Promise<void> {
  await api.delete('/cart/clear')
  selected.value.clear()
  lines.value = []
}

export function toggleSelect(skuId: number): void {
  if (selected.value.has(skuId)) selected.value.delete(skuId)
  else selected.value.add(skuId)
  lines.value.forEach(l => (l.selected = selected.value.has(l.skuId)))
}

export function toggleSelectAll(): void {
  if (isAllSelected.value) {
    selected.value.clear()
  } else {
    lines.value.forEach(l => selected.value.add(l.skuId))
  }
  lines.value.forEach(l => (l.selected = selected.value.has(l.skuId)))
}
