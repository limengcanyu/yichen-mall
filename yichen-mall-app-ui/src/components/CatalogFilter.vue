<script setup lang="ts">
import { computed, ref } from 'vue'
import { formatPriceRange, parsePriceRange } from '../utils/catalog'

const props = defineProps<{
  sort: string
  minPrice: number | null
  maxPrice: number | null
}>()

const emit = defineEmits<{
  (e: 'change', value: { sort: string; minPrice: number | null; maxPrice: number | null }): void
}>()

const show = ref(false)
const minInput = ref('')
const maxInput = ref('')
const error = ref('')

const rangeText = computed(() => formatPriceRange(props.minPrice, props.maxPrice))
const priceActive = computed(() => props.sort === 'priceAsc' || props.sort === 'priceDesc')

function emitChange(sort: string) {
  emit('change', { sort, minPrice: props.minPrice, maxPrice: props.maxPrice })
}

/** 价格按钮在升序/降序之间切换（默认先升序），其余按钮单选。 */
function pickPrice() {
  emitChange(props.sort === 'priceAsc' ? 'priceDesc' : 'priceAsc')
}

function open() {
  minInput.value = props.minPrice === null ? '' : String(props.minPrice)
  maxInput.value = props.maxPrice === null ? '' : String(props.maxPrice)
  error.value = ''
  show.value = true
}

function reset() {
  minInput.value = ''
  maxInput.value = ''
  error.value = ''
}

function confirm() {
  const parsed = parsePriceRange(minInput.value, maxInput.value)
  if (parsed.error) {
    error.value = parsed.error
    return
  }
  show.value = false
  emit('change', { sort: props.sort, minPrice: parsed.minPrice, maxPrice: parsed.maxPrice })
}

function clearRange() {
  emit('change', { sort: props.sort, minPrice: null, maxPrice: null })
}

defineExpose({ open })
</script>

<template>
  <div class="filter-wrap">
    <div class="filter-bar">
      <span
        class="filter-item"
        :class="{ active: sort === 'newest' }"
        @click="emitChange('newest')"
        >综合</span
      >
      <span class="filter-item" :class="{ active: sort === 'sales' }" @click="emitChange('sales')"
        >销量</span
      >
      <span class="filter-item price-item" :class="{ active: priceActive }" @click="pickPrice">
        价格
        <span class="arrows">
          <van-icon name="arrow-up" :class="{ on: sort === 'priceAsc' }" />
          <van-icon name="arrow-down" :class="{ on: sort === 'priceDesc' }" />
        </span>
      </span>
      <span class="filter-item filter-entry" :class="{ active: !!rangeText }" @click="open">
        筛选
        <span v-if="rangeText" class="dot" />
      </span>
    </div>
    <div v-if="rangeText" class="active-chips">
      <span class="chip">
        {{ rangeText }}
        <van-icon name="cross" size="11" @click="clearRange" />
      </span>
    </div>
  </div>

  <van-popup v-model:show="show" position="bottom" round :style="{ padding: '20px 16px 24px' }">
    <div class="popup-title">价格区间（按商品最低价筛选）</div>
    <div class="range-inputs">
      <input v-model="minInput" class="range-input" placeholder="最低价" inputmode="decimal" />
      <span class="dash">—</span>
      <input v-model="maxInput" class="range-input" placeholder="最高价" inputmode="decimal" />
    </div>
    <div v-if="error" class="range-error">{{ error }}</div>
    <div class="popup-actions">
      <van-button block plain round @click="reset">重置</van-button>
      <van-button block round type="primary" @click="confirm">确定</van-button>
    </div>
  </van-popup>
</template>

<style scoped>
.filter-wrap {
  position: sticky;
  top: 0;
  z-index: 5;
  background: #fff;
}
.filter-bar {
  display: flex;
  align-items: center;
  gap: 4px;
  padding: 8px 10px;
  border-bottom: 1px solid var(--line);
}
.filter-item {
  flex: 1;
  display: flex;
  align-items: center;
  justify-content: center;
  gap: 2px;
  font-size: 13px;
  color: #61677c;
  padding: 5px 0;
  border-radius: 14px;
  overflow: hidden;
  white-space: nowrap;
}
.filter-item.active {
  color: var(--brand);
  font-weight: 700;
  background: #eef0ff;
}
.filter-entry {
  position: relative;
}
.dot {
  position: absolute;
  top: 6px;
  right: 26px;
  width: 3px;
  height: 3px;
  border-radius: 50%;
  background: var(--brand);
}
.active-chips {
  display: flex;
  gap: 8px;
  padding: 8px 12px;
  border-bottom: 1px solid var(--line);
}
.chip {
  display: inline-flex;
  align-items: center;
  gap: 4px;
  padding: 4px 10px;
  border-radius: 12px;
  background: #eef0ff;
  color: var(--brand);
  font-size: 12px;
}
.arrows {
  display: flex;
  flex-direction: column;
  font-size: 8px;
  line-height: 0.7;
  color: #c4c8d4;
}
.arrows .on {
  color: var(--brand);
}
.popup-title {
  font-size: 14px;
  font-weight: 700;
  margin-bottom: 14px;
}
.range-inputs {
  display: flex;
  align-items: center;
  gap: 10px;
}
.range-input {
  flex: 1;
  height: 38px;
  border: 1px solid #e6e8f0;
  border-radius: 8px;
  padding: 0 12px;
  font-size: 14px;
  outline: none;
  background: #fafbff;
}
.dash {
  color: #c4c8d4;
}
.range-error {
  margin-top: 8px;
  font-size: 12px;
  color: #f04438;
}
.popup-actions {
  display: flex;
  gap: 12px;
  margin-top: 20px;
}
</style>
