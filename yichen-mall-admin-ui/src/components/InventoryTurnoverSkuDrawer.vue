<template>
  <el-drawer v-model="visible" :title="drawerTitle" size="560px" destroy-on-close @open="load">
    <div v-loading="loading" class="drawer-body">
      <template v-if="history">
        <div class="sku-head">
          <div>
            <div class="sku-name">{{ history.spuName || '商品已删除' }}</div>
            <div class="sku-sub yc-mono">{{ history.skuNo || '—' }} · {{ history.skuName || '—' }}</div>
          </div>
          <el-tag v-if="history.state" size="small" effect="plain" :type="stateTagType(history.state)">
            {{ stateTextOf(history.state, history.stateLabel) }}
          </el-tag>
          <el-tag v-else size="small" effect="plain" type="info">未找到</el-tag>
        </div>

        <div class="triple-card">
          <div>
            <div class="triple-label">当前可用库存</div>
            <div class="triple-value">{{ history.stock }}<small class="unit">件</small></div>
          </div>
          <div>
            <div class="triple-label">周转天数</div>
            <div class="triple-value">{{ turnoverText(history.turnoverDays) }}</div>
          </div>
          <div>
            <div class="triple-label">近 {{ history.months }} 月销量</div>
            <div class="triple-value">{{ totalSold }}<small class="unit">件</small></div>
          </div>
        </div>

        <div class="block">
          <div class="block-title">逐月销量</div>
          <div class="bars">
            <div v-for="(point, index) in history.points" :key="point.month" class="bar-col">
              <div class="bar-value">{{ point.soldQty }}</div>
              <div class="bar-track">
                <div
                  class="bar-fill"
                  :class="{ empty: heights[index] === 0 }"
                  :style="{ height: `${heights[index] || 2}%` }"
                />
              </div>
              <div class="bar-label">{{ point.label }}</div>
            </div>
          </div>
          <div v-if="maxSold === 0" class="empty-line">这 {{ history.months }} 个月一件没卖</div>
        </div>

        <div class="block notes">
          <div class="block-title">口径说明</div>
          <ul>
            <li>销量只看<strong>已付款</strong>订单：退款、取消、超时都<strong>不回退</strong>，与商品销量同口径，不能和看板 GMV 对照。</li>
            <li>周转天数 = 可用库存 ÷ 日均销量（日均 = 区间销量 ÷ 天数），无销量时无意义，显示 —。</li>
            <li>库存金额按<strong>可用库存 × 成本价</strong>；锁定件只展示不计价；未维护成本价时金额显示 —。</li>
          </ul>
        </div>
      </template>
      <div v-else-if="!loading" class="empty-line">没有拿到这个规格的数据</div>
    </div>
    <template #footer>
      <div class="drawer-footer">
        <el-button @click="visible = false">关闭</el-button>
      </div>
    </template>
  </el-drawer>
</template>

<script setup lang="ts">
import { computed, ref } from 'vue'
import { adminInventoryTurnoverHistory, type TurnoverHistory } from '../api'
import {
  barHeights,
  maxMonthSold,
  stateTagType,
  stateTextOf,
  turnoverText,
} from '../utils/inventoryTurnover'

const visible = defineModel<boolean>({ required: true })
const props = defineProps<{ skuId: number | null; days: number }>()

const loading = ref(false)
const history = ref<TurnoverHistory | null>(null)

const drawerTitle = computed(() => '规格周转 · 近 6 个月销量')

const heights = computed(() => (history.value ? barHeights(history.value.points) : []))
const maxSold = computed(() => (history.value ? maxMonthSold(history.value.points) : 0))
const totalSold = computed(() =>
  history.value ? history.value.points.reduce((sum, point) => sum + Number(point.soldQty || 0), 0) : 0,
)

async function load() {
  if (!props.skuId) {
    history.value = null
    return
  }
  loading.value = true
  try {
    // days 必须跟页面当前窗口一致，否则抽屉里的周转/状态会和排行行打架
    history.value = await adminInventoryTurnoverHistory(props.skuId, 6, props.days)
  } catch {
    history.value = null
  } finally {
    loading.value = false
  }
}
</script>

<style scoped>
.drawer-body {
  display: flex;
  flex-direction: column;
  gap: 18px;
}
.sku-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
}
.sku-name {
  font-size: 16px;
  font-weight: 700;
}
.sku-sub {
  font-size: 12px;
  color: var(--yc-muted);
  margin-top: 4px;
}
.triple-card {
  display: grid;
  grid-template-columns: repeat(3, minmax(0, 1fr));
  gap: 12px;
  padding: 16px 18px;
  border-radius: 14px;
  background: #f8fafc;
  border: 1px solid rgba(17, 24, 39, 0.06);
}
.triple-label {
  font-size: 12px;
  color: var(--yc-muted);
  font-weight: 600;
}
.triple-value {
  margin-top: 6px;
  font-size: 20px;
  font-weight: 700;
  font-variant-numeric: tabular-nums;
}
.unit {
  font-size: 12px;
  font-weight: 500;
  color: var(--yc-muted);
  margin-left: 3px;
}
.block {
  border: 1px solid rgba(17, 24, 39, 0.06);
  border-radius: 14px;
  padding: 14px 16px;
}
.block-title {
  font-size: 13px;
  font-weight: 700;
  margin-bottom: 12px;
}
.bars {
  display: grid;
  grid-template-columns: repeat(6, minmax(0, 1fr));
  gap: 10px;
  align-items: end;
}
.bar-col {
  display: flex;
  flex-direction: column;
  align-items: center;
  gap: 6px;
  min-width: 0;
}
.bar-value {
  font-size: 12px;
  color: var(--yc-muted);
  font-variant-numeric: tabular-nums;
}
.bar-track {
  width: 100%;
  height: 96px;
  display: flex;
  align-items: flex-end;
  background: #f1f5f9;
  border-radius: 8px;
  overflow: hidden;
}
.bar-fill {
  width: 100%;
  border-radius: 8px 8px 0 0;
  background: linear-gradient(180deg, #6366f1, #818cf8);
}
.bar-fill.empty {
  background: #e2e8f0;
}
.bar-label {
  font-size: 11px;
  color: var(--yc-muted);
}
.empty-line {
  margin-top: 10px;
  text-align: center;
  font-size: 12px;
  color: var(--yc-muted);
}
.notes ul {
  margin: 0;
  padding-left: 18px;
  font-size: 12px;
  line-height: 1.8;
  color: var(--yc-muted);
}
.drawer-footer {
  display: flex;
  justify-content: flex-end;
  gap: 10px;
}
</style>
