<template>
  <el-drawer
    :model-value="modelValue"
    :size="720"
    :title="row ? `${row.name} · ${row.memberCount} 人` : '分群清单'"
    @update:model-value="close"
  >
    <div v-if="row" class="drawer-body">
      <div class="seg-head">
        <div class="seg-head-line">
          <el-tag size="small" :type="segmentTagType(row.code)" effect="dark">{{
            row.name
          }}</el-tag>
          <span class="yc-mono muted">{{ row.code }}</span>
          <span class="strong">{{ segmentSummaryText(row) }}</span>
        </div>
        <p class="seg-action">{{ row.action }}</p>
      </div>

      <div class="seg-meta">
        <span>窗口：近 {{ days }} 天（按支付时间归集）</span>
        <span v-if="list && list.memberCount > list.items.length"
          >仅显示净额最高的前 {{ list.items.length }} 名，共 {{ list.memberCount }} 人</span
        >
      </div>

      <el-table
        v-loading="loading"
        :data="items"
        row-key="memberId"
        class="seg-table"
        :empty-text="row.code === 'LAPSED' ? '本期所有会员都有消费' : '该群暂时没有人'"
        @row-click="onRowClick"
      >
        <el-table-column label="手机号" width="116">
          <template #default="{ row: item }">
            <span class="yc-mono">{{ item.phone }}</span>
          </template>
        </el-table-column>
        <el-table-column label="昵称" min-width="84">
          <template #default="{ row: item }">{{ item.nickname || '—' }}</template>
        </el-table-column>
        <el-table-column label="等级" width="92">
          <template #default="{ row: item }">
            <el-tag size="small" effect="plain">{{ item.levelName }}</el-tag>
          </template>
        </el-table-column>
        <el-table-column label="R（天）" width="74" align="right">
          <template #default="{ row: item }">
            <span :class="{ muted: item.rDays === null }">{{ rDaysText(item.rDays) }}</span>
          </template>
        </el-table-column>
        <el-table-column label="单数" width="60" align="right">
          <template #default="{ row: item }">{{ item.orders }}</template>
        </el-table-column>
        <el-table-column label="净额" width="110" align="right">
          <template #default="{ row: item }">
            <span class="strong">¥{{ amountOrDash(item.netAmount) }}</span>
          </template>
        </el-table-column>
        <el-table-column label="最近购买" min-width="144">
          <template #default="{ row: item }">
            <div class="time-cell">
              <template v-if="item.lastPayTime">
                <span class="yc-mono">{{ item.lastPayTime }}</span>
              </template>
              <template v-else>
                <el-tag size="small" type="info" effect="plain">未消费</el-tag>
                <span class="muted yc-mono">{{ item.createdAt || '—' }} 注册</span>
              </template>
            </div>
          </template>
        </el-table-column>
      </el-table>

      <p class="seg-foot muted">
        8 个消费群按「净额降序 → R 升序 → 会员 ID 升序」排列；本期未消费按「注册时间降序」排列，
        新注册未买的优先触达。点任意一行看画像。
      </p>
    </div>
  </el-drawer>
</template>

<script setup lang="ts">
import { computed, ref, watch } from 'vue'
import { adminMemberRfmMembers, type RfmMemberList, type RfmSegmentRow } from '../api'
import {
  amountOrDash,
  rDaysText,
  segmentSummaryText,
  segmentTagType,
} from '../utils/memberRfm'

const props = defineProps<{
  modelValue: boolean
  row: RfmSegmentRow | null
  days: number
}>()

const emit = defineEmits<{
  (e: 'update:modelValue', value: boolean): void
  (e: 'open-profile', memberId: number): void
}>()

const loading = ref(false)
const list = ref<RfmMemberList | null>(null)

const items = computed(() => list.value?.items ?? [])

function close(value: boolean) {
  emit('update:modelValue', value)
}

async function load() {
  if (!props.row) {
    return
  }
  loading.value = true
  try {
    list.value = await adminMemberRfmMembers({
      segment: props.row.code,
      days: props.days,
      limit: 50,
    })
  } finally {
    loading.value = false
  }
}

function onRowClick(item: { memberId: number }) {
  emit('open-profile', item.memberId)
}

watch(
  () => [props.modelValue, props.row?.code, props.days] as const,
  ([visible]) => {
    if (visible) {
      list.value = null
      void load()
    }
  },
)
</script>

<style scoped>
.drawer-body {
  display: flex;
  flex-direction: column;
  gap: 14px;
}
.seg-head {
  padding: 14px 16px;
  border-radius: 12px;
  background: #f8fafc;
  border: 1px solid rgba(17, 24, 39, 0.06);
}
.seg-head-line {
  display: flex;
  align-items: center;
  gap: 10px;
  flex-wrap: wrap;
}
.seg-action {
  margin: 8px 0 0;
  color: #475569;
  font-size: 13px;
}
.seg-meta {
  display: flex;
  gap: 16px;
  flex-wrap: wrap;
  color: #64748b;
  font-size: 12px;
}
.seg-table {
  width: 100%;
}
.seg-table :deep(.el-table__row) {
  cursor: pointer;
}
.time-cell {
  display: flex;
  flex-direction: column;
  gap: 2px;
  font-size: 11px;
  line-height: 1.45;
  white-space: normal;
  word-break: break-all;
}
.time-cell :deep(.el-tag) {
  align-self: flex-start;
}
.seg-foot {
  margin: 0;
  font-size: 12px;
  line-height: 1.7;
}
.muted {
  color: #94a3b8;
}
.strong {
  font-weight: 600;
}
</style>
