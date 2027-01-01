<template>
  <el-drawer
    :model-value="modelValue"
    :size="680"
    title="清理超时售后"
    destroy-on-close
    :close-on-click-modal="false"
    @update:model-value="emit('update:modelValue', $event)"
  >
    <div v-loading="loading" class="drawer-body">
      <el-alert
        type="info"
        :closable="false"
        show-icon
        class="head-alert"
        :title="headTitle"
      />

      <div class="sum-grid">
        <div class="sum-cell">
          <span>阈值</span>
          <b>{{ timeoutDays > 0 ? `${timeoutDays} 天` : '已关闭' }}</b>
        </div>
        <div class="sum-cell">
          <span>扫到待退货</span>
          <b>{{ scanned }}</b>
        </div>
        <div class="sum-cell">
          <span>{{ executed ? '已关闭' : '可关闭' }}</span>
          <b class="strong">{{ executed ? closed : closeable }}</b>
        </div>
      </div>

      <p class="hint">
        到期日当天仍可操作，<strong>超过到期日才算超期</strong>；关闭只释放订单售后额度
        （整单售后还会把订单从「退款中」退回申请前状态），<strong>不退款、不动库存、不退券</strong>。
      </p>

      <el-table v-if="items.length" :data="items" size="small" class="rows" border>
        <el-table-column label="售后单" min-width="196">
          <template #default="{ row }">
            <span class="yc-mono">{{ row.refundNo }}</span>
            <div class="muted small">{{ row.typeLabel }} · {{ row.quantityTotal }} 件</div>
          </template>
        </el-table-column>
        <el-table-column label="订单号" min-width="186">
          <template #default="{ row }">
            <span class="yc-mono small">{{ row.orderNo }}</span>
            <div class="muted small">进 4 于 {{ dateTime(row.anchor) }}</div>
          </template>
        </el-table-column>
        <el-table-column label="到期" width="100">
          <template #default="{ row }">
            {{ dateOnly(row.deadline) }}
          </template>
        </el-table-column>
        <el-table-column label="滞期" width="66" align="right">
          <template #default="{ row }">
            <span class="overdue">{{ row.overdueDays }} 天</span>
          </template>
        </el-table-column>
        <el-table-column v-if="executed" label="结果" width="80">
          <template #default="{ row }">
            <el-tag size="small" :type="resultTagType(row.result)" effect="light">
              {{ resultText(row.result) }}
            </el-tag>
          </template>
        </el-table-column>
      </el-table>

      <p v-else-if="!loading" class="empty">
        {{ timeoutDays > 0 ? '没有超过时限仍未寄回的售后单，不用清理' : '自动关闭已关闭（阈值为 0）' }}
      </p>

      <div class="footnote">
        <p>
          <strong>为什么只关这一档</strong>：待商家收货、待商家补发责任在商家，自动关等于吞掉退款/补发义务；
          待买家补款另有 72 小时补款时限（只提示不关单）。
        </p>
        <p>
          <strong>买家侧</strong>：售后卡会显示「已超时关闭」与原因，额度已释放，同一件可重新申请
          （仍受「确认收货后 15 天」的售后期限约束）。如买家其实已寄出，请联系商家改用其它方式处理。
        </p>
      </div>
    </div>

    <template #footer>
      <div class="footer">
        <span class="muted">{{ footerHint }}</span>
        <div>
          <el-button @click="emit('update:modelValue', false)">{{ executed ? '完成' : '取消' }}</el-button>
          <el-button
            v-if="!executed"
            type="primary"
            :disabled="closeable === 0"
            :loading="running"
            @click="runClose"
          >
            关闭 {{ closeable }} 单
          </el-button>
        </div>
      </div>
    </template>
  </el-drawer>
</template>

<script setup lang="ts">
import { computed, ref, watch } from 'vue'
import { ElMessage } from 'element-plus'
import { adminRefundAutoClose, type RefundTimeoutItem } from '../api'

const props = defineProps<{ modelValue: boolean }>()

const emit = defineEmits<{
  'update:modelValue': [value: boolean]
  closed: [count: number]
}>()

const loading = ref(false)
const running = ref(false)
const executed = ref(false)
const timeoutDays = ref(0)
const scanned = ref(0)
const closeable = ref(0)
const closed = ref(0)
const items = ref<RefundTimeoutItem[]>([])

const headTitle = computed(() =>
  executed.value
    ? `已清理 ${closed.value} 单：状态转「已超时关闭」，额度与名额已释放`
    : '先预览再执行：默认只读，不写任何数据',
)

const footerHint = computed(() => {
  if (executed.value) {
    return closed.value > 0 ? '如需查看结果，可切到「已超时关闭」页签' : '没有单被关闭'
  }
  return '逐单独立事务，允许部分成功'
})

watch(
  () => props.modelValue,
  visible => {
    if (!visible) {
      return
    }
    executed.value = false
    closed.value = 0
    void preview()
  },
  { immediate: true },
)

async function preview() {
  loading.value = true
  try {
    const result = await adminRefundAutoClose(true)
    timeoutDays.value = result.timeoutDays
    scanned.value = result.scanned
    closeable.value = result.closeable
    items.value = result.items || []
  } catch (e) {
    ElMessage.error(e instanceof Error ? e.message : '预览失败')
  } finally {
    loading.value = false
  }
}

async function runClose() {
  running.value = true
  try {
    const result = await adminRefundAutoClose(false)
    timeoutDays.value = result.timeoutDays
    scanned.value = result.scanned
    closeable.value = result.closeable
    closed.value = result.closed
    items.value = result.items || []
    executed.value = true
    if (result.closed > 0) {
      ElMessage.success(`已关闭 ${result.closed} 单超时售后`)
      emit('closed', result.closed)
    } else {
      ElMessage.info('没有单被关闭（可能已被他人处理）')
    }
  } catch (e) {
    ElMessage.error(e instanceof Error ? e.message : '执行失败')
  } finally {
    running.value = false
  }
}

function dateOnly(raw?: string | null): string {
  if (!raw) return '—'
  return String(raw).slice(0, 10)
}

function dateTime(raw?: string | null): string {
  if (!raw) return '—'
  return String(raw).replace('T', ' ').slice(0, 16)
}

function resultText(result?: string): string {
  if (result === 'SUCCESS') return '已关闭'
  if (result === 'SKIPPED') return '已跳过'
  if (result === 'FAILED') return '失败'
  return '—'
}

function resultTagType(result?: string): 'success' | 'info' | 'danger' {
  if (result === 'SUCCESS') return 'success'
  if (result === 'FAILED') return 'danger'
  return 'info'
}
</script>

<style scoped>
.drawer-body {
  padding: 4px 20px 20px;
}
.head-alert {
  margin-bottom: 12px;
}
.sum-grid {
  display: grid;
  grid-template-columns: repeat(3, minmax(0, 1fr));
  gap: 10px;
  margin-bottom: 12px;
}
.sum-cell {
  display: flex;
  flex-direction: column;
  gap: 4px;
  padding: 10px 12px;
  border-radius: 10px;
  background: #f8fafc;
  border: 1px solid rgba(17, 24, 39, 0.06);
  font-size: 12px;
}
.sum-cell b {
  font-size: 15px;
  color: #0f172a;
  font-variant-numeric: tabular-nums;
}
.sum-cell b.strong {
  color: #b45309;
}
.hint {
  margin: 0 0 12px;
  font-size: 12px;
  line-height: 1.7;
  color: #64748b;
}
.hint strong {
  color: #334155;
}
.rows {
  margin-bottom: 12px;
}
.small {
  font-size: 12px;
}
.overdue {
  color: #b45309;
  font-variant-numeric: tabular-nums;
}
.empty {
  margin: 12px 0;
  font-size: 13px;
  color: #94a3b8;
  text-align: center;
}
.footnote {
  margin-top: 10px;
  font-size: 12px;
  line-height: 1.8;
  color: #64748b;
}
.footnote p {
  margin: 4px 0;
}
.footnote strong {
  color: #334155;
}
.muted {
  color: #94a3b8;
}
.footer {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  font-size: 12px;
}
</style>
