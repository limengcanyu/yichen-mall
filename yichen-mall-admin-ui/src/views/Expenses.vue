<template>
  <div class="yc-fade">
    <div class="yc-page-head">
      <div>
        <h1>费用支出</h1>
        <p>
          采购付款之外的钱往哪走：房租、水电、工资、物流、办公、营销、其他。费用必须<strong>挂到资金账户</strong>，
          所以它和采购付款一起构成账户的「流出腿」，余额 = 期初 + 回款 − 付款 − 费用。
          <strong>撤销只改状态</strong>：不删行、不写反向流水，合计与余额自动回加
        </p>
      </div>
      <div class="head-actions">
        <el-button type="primary" :icon="Plus" @click="openCreate">登记费用</el-button>
        <el-button :icon="Refresh" :loading="loading" @click="load">刷新</el-button>
      </div>
    </div>

    <div v-loading="loading" class="yc-card">
      <div class="kpi-grid">
        <div class="kpi-card">
          <div class="kpi-label">有效费用合计（{{ rangeLabel }}）</div>
          <div class="kpi-value">{{ formatBalance(totals.expenseTotal) }}</div>
          <div class="kpi-sub">{{ totals.from && totals.to ? `${totals.from} ~ ${totals.to}` : '按筛选区间' }} · 全店口径</div>
        </div>
        <div class="kpi-card">
          <div class="kpi-label">有效笔数</div>
          <div class="kpi-value">{{ totals.expenseCount }}</div>
          <div class="kpi-sub">只算未撤销的单 · 全店口径</div>
        </div>
        <div class="kpi-card">
          <div class="kpi-label">已撤销笔数</div>
          <div class="kpi-value muted">{{ totals.voidedCount }}</div>
          <div class="kpi-sub">行内可见撤销原因 · 全店口径</div>
        </div>
      </div>

      <section class="block">
        <div class="block-head">
          <span class="block-title">费用明细</span>
          <span class="filter-bar">
            <el-date-picker
              v-model="range"
              type="daterange"
              size="small"
              value-format="YYYY-MM-DD"
              start-placeholder="开始日期"
              end-placeholder="结束日期"
              range-separator="→"
              class="date-range"
              @change="reload"
            />
            <el-select v-model="category" size="small" class="cat" placeholder="科目" @change="reload">
              <el-option label="全部科目" :value="ALL_CATEGORY" />
              <el-option
                v-for="item in EXPENSE_CATEGORY_OPTIONS"
                :key="item.value"
                :label="item.label"
                :value="item.value"
              />
            </el-select>
            <el-select v-model="status" size="small" class="cat" @change="reload">
              <el-option label="全部状态" :value="ALL_STATUS" />
              <el-option label="有效" :value="EXPENSE_STATUS_ACTIVE" />
              <el-option label="已撤销" :value="EXPENSE_STATUS_VOIDED" />
            </el-select>
            <el-input
              v-model="keyword"
              size="small"
              placeholder="单号 / 经办人 / 备注"
              clearable
              maxlength="32"
              class="search-input"
              @keyup.enter="reload"
              @clear="reload"
            >
              <template #append>
                <el-button :icon="Search" @click="reload" />
              </template>
            </el-input>
          </span>
        </div>

        <el-table :data="rows" row-key="id" size="small" empty-text="这段区间没有费用">
          <el-table-column label="费用单号" width="148">
            <template #default="{ row }">
              <span class="yc-mono">{{ row.expenseNo }}</span>
            </template>
          </el-table-column>
          <el-table-column label="科目" width="68">
            <template #default="{ row }">
              <el-tag size="small" effect="plain">{{ row.categoryLabel }}</el-tag>
            </template>
          </el-table-column>
          <el-table-column label="金额" width="96" align="right">
            <template #default="{ row }">
              <span :class="{ 'voided-text': row.status === EXPENSE_STATUS_VOIDED }">
                {{ formatBalance(row.amount) }}
              </span>
            </template>
          </el-table-column>
          <el-table-column label="支出账户" min-width="136">
            <template #default="{ row }">{{ row.accountName || '—' }}</template>
          </el-table-column>
          <el-table-column label="费用日期" width="96">
            <template #default="{ row }">
              <span class="yc-mono">{{ row.expenseDate || '—' }}</span>
            </template>
          </el-table-column>
          <el-table-column label="经办人" width="84">
            <template #default="{ row }">{{ row.handler || '—' }}</template>
          </el-table-column>
          <el-table-column label="状态" width="76">
            <template #default="{ row }">
              <el-tag size="small" effect="light" :type="expenseStatusTagType(row.status)">
                {{ row.statusLabel }}
              </el-tag>
            </template>
          </el-table-column>
          <el-table-column label="备注 / 撤销原因" min-width="168">
            <template #default="{ row }">
              <span :class="{ up: row.status === EXPENSE_STATUS_VOIDED }">{{ remarkText(row as ExpenseRow) }}</span>
            </template>
          </el-table-column>
          <el-table-column label="操作" width="108" align="right">
            <template #default="{ row }">
              <span class="ops">
                <el-button
                  link
                  type="primary"
                  :disabled="row.status === EXPENSE_STATUS_VOIDED"
                  @click="openEdit(row as ExpenseRow)"
                >
                  编辑
                </el-button>
                <el-button
                  link
                  type="danger"
                  :disabled="row.status === EXPENSE_STATUS_VOIDED"
                  @click="voidExpense(row as ExpenseRow)"
                >
                  撤销
                </el-button>
              </span>
            </template>
          </el-table-column>
        </el-table>

        <div class="pager">
          <el-pagination
            v-model:current-page="pageNo"
            :page-size="pageSize"
            :total="total"
            layout="total, prev, pager, next"
            small
            background
            @current-change="load"
          />
        </div>
      </section>

      <div class="footnote">
        <p>
          <strong>科目内置 7 类</strong>：房租 / 水电 / 工资 / 物流 / 办公 / 营销 / 其他，不做字典维护——
          中小店铺够用，新增科目要走发版（避免科目树变成第二套会计科目）。
        </p>
        <p>
          <strong>撤销不是删除</strong>：撤销后行仍在列表里（灰字 + 撤销原因），但不计入合计、不参与账户余额；
          重复撤销幂等返回当前单，不会重复回加。
        </p>
        <p>
          <strong>账户名是快照</strong>：费用单里存的是登记当时的账户名，账户改名不回刷历史单（对账要看当时的凭证）。
        </p>
        <p>
          <strong>不动库存</strong>：费用与货无关，既不写库存流水也不影响商品成本；采购到货的成本仍走应付与采购金额口径。
        </p>
      </div>
    </div>

    <ExpenseCreateDrawer v-model="drawerVisible" :expense="editing" @saved="load" />
  </div>
</template>

<script setup lang="ts">
import { ElMessage, ElMessageBox } from 'element-plus'
import { Plus, Refresh, Search } from '@element-plus/icons-vue'
import { computed, onMounted, ref } from 'vue'
import { adminExpenseList, adminExpenseVoid, type ExpenseRow, type ExpenseTotals } from '../api'
import ExpenseCreateDrawer from '../components/ExpenseCreateDrawer.vue'
import {
  EXPENSE_CATEGORY_OPTIONS,
  EXPENSE_STATUS_ACTIVE,
  EXPENSE_STATUS_VOIDED,
  expenseStatusTagType,
  journalRangeOf,
} from '../utils/cashJournal'
import { formatBalance } from '../utils/paymentAccount'

const pageSize = 20
/** 「全部」占位值：后端把非 0/1 的状态、非白名单科目都归一成不筛。 */
const ALL_CATEGORY = 0
const ALL_STATUS = 9

const loading = ref(false)
const pageNo = ref(1)
const total = ref(0)
const rows = ref<ExpenseRow[]>([])
const keyword = ref('')
const category = ref<number>(ALL_CATEGORY)
const status = ref<number>(ALL_STATUS)
const range = ref<[string, string] | null>(null)
const totals = ref<ExpenseTotals>({ from: '', to: '', expenseTotal: 0, expenseCount: 0, voidedCount: 0 })

const drawerVisible = ref(false)
const editing = ref<ExpenseRow | null>(null)

const rangeLabel = computed(() => {
  const from = (totals.value.from ?? '').trim()
  const to = (totals.value.to ?? '').trim()
  if (!from || !to) return '近 30 天'
  return from === to ? from : `${from} 起`
})

onMounted(() => {
  const today = todayText()
  const span = journalRangeOf(30, today)
  range.value = [span.from, span.to]
  void load()
})

function todayText(): string {
  const now = new Date()
  const m = String(now.getMonth() + 1).padStart(2, '0')
  const d = String(now.getDate()).padStart(2, '0')
  return `${now.getFullYear()}-${m}-${d}`
}

function reload() {
  pageNo.value = 1
  void load()
}

async function load() {
  loading.value = true
  try {
    const text = keyword.value.trim()
    const data = await adminExpenseList({
      from: range.value?.[0],
      to: range.value?.[1],
      keyword: text === '' ? undefined : text,
      category: category.value === ALL_CATEGORY ? undefined : category.value,
      status: status.value === ALL_STATUS ? undefined : status.value,
      pageNo: pageNo.value,
      pageSize,
    })
    rows.value = data.rows
    total.value = data.total
    totals.value = data.totals
  } catch (e) {
    ElMessage.error(e instanceof Error ? e.message : '费用列表加载失败')
  } finally {
    loading.value = false
  }
}

function openCreate() {
  editing.value = null
  drawerVisible.value = true
}

function openEdit(row: ExpenseRow) {
  editing.value = row
  drawerVisible.value = true
}

async function voidExpense(row: ExpenseRow) {
  const reason = await askVoidReason(row)
  if (!reason) {
    return
  }
  try {
    await adminExpenseVoid(row.id, reason)
    ElMessage.success('已撤销')
    await load()
  } catch (e) {
    ElMessage.error(e instanceof Error ? e.message : '撤销失败')
  }
}

/** 弹撤销原因；用户取消或留空一律返回 null（不提交）。 */
async function askVoidReason(row: ExpenseRow): Promise<string | null> {
  try {
    const result = await ElMessageBox.prompt(
      `撤销「${row.expenseNo}」（${row.categoryLabel} ${formatBalance(row.amount)}）后，`
        + '这笔费用不再计入账户余额与区间合计，但行仍保留在列表里。请填写撤销原因。',
      '撤销费用',
      {
        confirmButtonText: '确认撤销',
        cancelButtonText: '取消',
        inputPlaceholder: '撤销原因，最多 100 字',
        inputValidator: (value: string) => ((value ?? '').trim() ? true : '请填写撤销原因'),
        type: 'warning',
      },
    )
    const text = (result.value ?? '').trim()
    return text === '' ? null : text
  } catch {
    return null
  }
}

/** 已撤销优先展示撤销原因（对账时最需要看的字段）。 */
function remarkText(row: ExpenseRow): string {
  if (row.status === EXPENSE_STATUS_VOIDED) {
    return (row.voidReason ?? '').trim() || '已撤销'
  }
  return (row.remark ?? '').trim() || '—'
}
</script>

<style scoped>
.head-actions {
  display: flex;
  align-items: center;
  gap: 12px;
  flex-shrink: 0;
  white-space: nowrap;
}
.kpi-grid {
  display: grid;
  grid-template-columns: repeat(3, minmax(0, 1fr));
  gap: 12px;
}
.kpi-card {
  padding: 12px 14px;
  background: #fff;
  border: 1px solid #e2e8f0;
  border-radius: 10px;
}
.kpi-label {
  font-size: 12px;
  color: #94a3b8;
}
.kpi-value {
  font-size: 22px;
  font-weight: 600;
  color: #0f172a;
  font-variant-numeric: tabular-nums;
  margin: 4px 0 2px;
}
.kpi-value.muted {
  color: #94a3b8;
}
.kpi-sub {
  font-size: 12px;
  color: #64748b;
  line-height: 1.6;
}
.block {
  margin-top: 14px;
}
.block-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  flex-wrap: wrap;
  margin-bottom: 8px;
}
.block-title {
  font-size: 13px;
  font-weight: 600;
  color: #0f172a;
}
.filter-bar {
  display: flex;
  align-items: center;
  gap: 8px;
  flex-wrap: wrap;
  font-size: 12px;
}
.date-range {
  width: 236px;
}
.cat {
  width: 104px;
}
.search-input {
  width: 200px;
}
.ops :deep(.el-button + .el-button) {
  margin-left: 6px;
}
.pager {
  display: flex;
  justify-content: flex-end;
  padding-top: 12px;
}
.voided-text {
  color: #94a3b8;
  text-decoration: line-through;
}
.up {
  color: #b91c1c;
}
.muted {
  color: #94a3b8;
}
.footnote {
  margin-top: 16px;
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
</style>
