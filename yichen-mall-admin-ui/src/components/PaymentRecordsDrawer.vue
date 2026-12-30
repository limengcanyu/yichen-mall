<template>
  <el-drawer
    :model-value="modelValue"
    :size="1000"
    title="付款记录"
    destroy-on-close
    @update:model-value="emit('update:modelValue', $event)"
  >
    <div class="drawer-body">
      <div class="tools">
        <el-select
          v-model="supplierId"
          size="small"
          filterable
          clearable
          placeholder="全部供应商"
          class="supplier-select"
          @change="reload"
        >
          <el-option v-for="item in suppliers" :key="item.id" :label="item.name" :value="item.id" />
        </el-select>
        <el-input
          v-model="keyword"
          size="small"
          placeholder="付款单号 / 供应商名"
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
        <span class="muted">共 {{ total }} 笔 · 撤销后仍留在这里，金额统计不再计入</span>
        <el-button size="small" :icon="Refresh" :loading="loading" @click="load">刷新</el-button>
      </div>

      <el-table
        v-loading="loading"
        :data="rows"
        row-key="id"
        empty-text="还没有付款记录"
        size="small"
      >
        <el-table-column type="expand">
          <template #default="{ row }">
            <div class="expanded">
              <div class="expanded-title muted">冲销的到货单（{{ row.itemCount }}）</div>
              <div v-for="item in row.items" :key="item.id" class="expanded-item">
                <span class="yc-mono">{{ item.receiptNo }}</span>
                <span class="ticket-ref" :class="{ muted: !item.invoiceNo }">
                  {{ item.invoiceNo ? `票 ${item.invoiceNo}` : '无票（历史付款）' }}
                </span>
                <span class="amount">{{ moneyText(item.amount) }}</span>
              </div>
            </div>
          </template>
        </el-table-column>
        <el-table-column label="付款单号" min-width="138">
          <template #default="{ row }">
            <span class="yc-mono strong">{{ row.paymentNo }}</span>
            <div v-if="row.remark" class="sub-line muted">{{ row.remark }}</div>
          </template>
        </el-table-column>
        <el-table-column label="供应商" min-width="112">
          <template #default="{ row }">{{ row.supplierName }}</template>
        </el-table-column>
        <el-table-column label="付款时间" width="128">
          <template #default="{ row }">{{ dateTimeText(row.paidAt) }}</template>
        </el-table-column>
        <el-table-column label="金额" width="96" align="right">
          <template #default="{ row }">
            <span :class="{ 'voided-text': row.status === 1 }">{{ moneyText(row.amount) }}</span>
          </template>
        </el-table-column>
        <el-table-column label="方式" width="72">
          <template #default="{ row }">{{ row.methodLabel }}</template>
        </el-table-column>
        <el-table-column label="账户" width="112">
          <template #default="{ row }">
            <span :class="{ muted: !row.accountName }">{{ accountCellText(row.accountName) }}</span>
          </template>
        </el-table-column>
        <el-table-column label="状态" width="88">
          <template #default="{ row }">
            <el-tag size="small" :type="paymentStatusTagTypeOf(row.status)" effect="light">
              {{ row.statusLabel }}
            </el-tag>
            <div v-if="row.voidReason" class="sub-line up">{{ row.voidReason }}</div>
          </template>
        </el-table-column>
        <el-table-column label="登记" width="64">
          <template #default="{ row }">{{ row.createdBy || '—' }}</template>
        </el-table-column>
        <el-table-column label="操作" width="64" align="right">
          <template #default="{ row }">
            <el-button
              v-if="row.status === 0"
              link
              type="danger"
              @click="voidOne(row as PaymentRecord)"
              >撤销</el-button
            >
            <span v-else class="muted">—</span>
          </template>
        </el-table-column>
      </el-table>

      <div class="pager">
        <el-pagination
          v-model:current-page="pageNo"
          background
          layout="total, prev, pager, next"
          :total="total"
          :page-size="pageSize"
          @current-change="load"
        />
      </div>

      <div class="footnote">
        <p>
          <strong>账户列</strong>：显示付款时选的资金账户，没选或历史单一律 <code>—</code>（未指定账户），
          这类付款不进任何账户余额——去「资金账户」页看未归户金额。
        </p>
        <p>
          <strong>撤销只置状态</strong>：付款单状态
          <code>0 有效 → 1 已撤销</code> 条件更新，冲销明细原样保留，
          被冲的到货单已付金额随之自动回落（统计一律按
          <code>status = 0</code> 过滤）。重复撤销幂等返回当前单。
        </p>
        <p>
          <strong>为什么不做删除</strong>：付款是资金动作，删了就没有痕迹；撤销 +
          原因既保留了「谁在什么时候撤的」， 也让账能对上（撤销原因必填，最多 100 字）。
        </p>
      </div>
    </div>
  </el-drawer>
</template>

<script setup lang="ts">
import { ref, watch } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { Refresh, Search } from '@element-plus/icons-vue'
import {
  adminPaymentList,
  adminPaymentVoid,
  adminSuppliers,
  type PaymentRecord,
  type SupplierRow,
} from '../api'
import { accountCellText } from '../utils/paymentAccount'
import { dateTimeText, moneyText, paymentStatusTagTypeOf } from '../utils/payable'

const props = defineProps<{
  modelValue: boolean
}>()

const emit = defineEmits<{
  'update:modelValue': [value: boolean]
  changed: []
}>()

const suppliers = ref<SupplierRow[]>([])
const supplierId = ref<number | null>(null)
const keyword = ref('')
const pageNo = ref(1)
const pageSize = 20
const loading = ref(false)
const rows = ref<PaymentRecord[]>([])
const total = ref(0)

watch(
  () => props.modelValue,
  visible => {
    if (!visible) {
      return
    }
    pageNo.value = 1
    supplierId.value = null
    keyword.value = ''
    void loadSuppliers()
    void load()
  },
  { immediate: true },
)

async function loadSuppliers() {
  try {
    suppliers.value = (await adminSuppliers({ pageNo: 1, pageSize: 100 })).records
  } catch {
    suppliers.value = []
  }
}

function reload() {
  pageNo.value = 1
  void load()
}

async function load() {
  loading.value = true
  try {
    const text = keyword.value.trim()
    const page = await adminPaymentList({
      supplierId: supplierId.value ?? undefined,
      keyword: text === '' ? undefined : text,
      pageNo: pageNo.value,
      pageSize,
    })
    rows.value = page.records
    total.value = page.total
  } catch (e) {
    ElMessage.error(e instanceof Error ? e.message : '付款记录加载失败')
  } finally {
    loading.value = false
  }
}

async function voidOne(row: PaymentRecord) {
  try {
    const result = await ElMessageBox.prompt(
      `撤销 ${row.paymentNo}（${moneyText(row.amount)}），冲销明细会保留、已付金额自动回落。`,
      '撤销付款单',
      {
        confirmButtonText: '确认撤销',
        cancelButtonText: '取消',
        inputPlaceholder: '撤销原因，如 银行退票 / 登记错单',
        inputValidator: value => (value && value.trim() !== '' ? true : '请填写撤销原因'),
      },
    )
    await adminPaymentVoid(row.id, result.value.trim())
    ElMessage.success('已撤销')
    emit('changed')
    await load()
  } catch (e) {
    if (e === 'cancel' || e === 'close') {
      return
    }
    ElMessage.error(e instanceof Error ? e.message : '撤销失败')
  }
}
</script>

<style scoped>
.drawer-body {
  padding: 4px 20px 20px;
}
.tools {
  display: flex;
  align-items: center;
  gap: 10px;
  flex-wrap: wrap;
  margin-bottom: 10px;
  font-size: 12px;
}
.supplier-select {
  width: 200px;
}
.search-input {
  width: 240px;
}
.expanded {
  padding: 6px 16px 10px 48px;
}
.expanded-title {
  font-size: 12px;
  margin-bottom: 4px;
}
.expanded-item {
  display: flex;
  justify-content: space-between;
  gap: 16px;
  font-size: 12px;
  padding: 2px 0;
}
.ticket-ref {
  font-size: 11px;
  color: #475569;
  margin-left: 8px;
}
.amount {
  color: #0f172a;
}
.sub-line {
  font-size: 12px;
  margin-top: 2px;
}
.pager {
  display: flex;
  justify-content: flex-end;
  padding-top: 12px;
}
.muted {
  color: #94a3b8;
}
.up {
  color: #dc2626;
}
.voided-text {
  color: #94a3b8;
  text-decoration: line-through;
}
.footnote {
  margin-top: 14px;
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
.footnote code {
  background: #f1f5f9;
  padding: 0 4px;
  border-radius: 4px;
}
</style>
