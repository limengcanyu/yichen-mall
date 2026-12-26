<template>
  <el-drawer
    :model-value="modelValue"
    title="供应商对账明细"
    size="1120px"
    destroy-on-close
    @update:model-value="onVisible"
  >
    <div v-loading="loading" class="drawer-body">
      <template v-if="supplier">
        <div class="detail-head">
          <div>
            <div class="detail-name">{{ supplier.supplierName }}</div>
            <div class="sub-line muted">
              统计区间 <span class="yc-mono">{{ from }} ~ {{ to }}</span>
              {{
                supplier.supplierId === null ? '· 补货单未指定供应商' : `· #${supplier.supplierId}`
              }}
            </div>
          </div>
          <el-tag v-if="supplier.supplierId === null" size="small" effect="plain" type="info"
            >未指定</el-tag
          >
        </div>

        <el-descriptions :column="3" border size="small" class="detail-desc">
          <el-descriptions-item label="到货"
            >{{ formatQty(supplier.arrivedQty) }} 件</el-descriptions-item
          >
          <el-descriptions-item label="入库"
            >{{ formatQty(supplier.receivedQty) }} 件</el-descriptions-item
          >
          <el-descriptions-item label="拒收">
            {{ formatQty(supplier.rejectedQty) }} 件（{{
              rejectRateText(supplier.rejectedQty, supplier.arrivedQty)
            }}）
          </el-descriptions-item>
          <el-descriptions-item label="已退 / 已占">
            {{ formatQty(supplier.returnedQty) }} 件
          </el-descriptions-item>
          <el-descriptions-item label="待退余额">
            {{ formatQty(supplier.pendingReturnQty) }} 件
          </el-descriptions-item>
          <el-descriptions-item label="入库金额">
            <span :class="{ muted: supplier.receivedAmount == null }">{{
              formatMoney(supplier.receivedAmount)
            }}</span>
            <span v-if="Number(supplier.missingCostCount ?? 0) > 0" class="cost-missing">
              （{{ supplier.missingCostCount }} 行缺成本价）
            </span>
          </el-descriptions-item>
          <el-descriptions-item label="覆盖">
            {{ formatQty(supplier.receiptCount) }} 批次 / {{ formatQty(supplier.orderCount) }} 单 /
            {{ formatQty(supplier.skuCount) }} 个 SKU
          </el-descriptions-item>
        </el-descriptions>

        <div class="line-block">
          <div class="line-head">
            <h4>逐到货明细</h4>
            <div class="line-tools">
              <el-input
                v-model="skuNo"
                placeholder="SKU 编码（精确）"
                clearable
                maxlength="32"
                class="sku-input"
                @keyup.enter="reload"
                @clear="reload"
              />
              <el-button :icon="Search" @click="reload">筛选</el-button>
            </div>
          </div>

          <el-table :data="records" size="small" empty-text="该供应商在此区间没有到货明细">
            <el-table-column label="到货单号" width="158">
              <template #default="{ row }">
                <span class="yc-mono">{{ row.receiptNo || '—' }}</span>
                <div class="sub-line muted">{{ formatDateTime(row.receiptCreatedAt) }}</div>
              </template>
            </el-table-column>
            <el-table-column label="补货单号" width="132">
              <template #default="{ row }">
                <span class="yc-mono">{{ row.replenishNo || '—' }}</span>
              </template>
            </el-table-column>
            <el-table-column label="SKU · 名称" min-width="168">
              <template #default="{ row }">
                <div class="yc-mono">{{ row.skuNo || '—' }}</div>
                <div class="sub-line muted">{{ row.skuName || '—' }}</div>
              </template>
            </el-table-column>
            <el-table-column label="到货" width="64" align="right">
              <template #default="{ row }">{{ formatQty(row.arrivedQty) }}</template>
            </el-table-column>
            <el-table-column label="入库" width="64" align="right">
              <template #default="{ row }">{{ formatQty(row.receivedQty) }}</template>
            </el-table-column>
            <el-table-column label="拒收" width="64" align="right">
              <template #default="{ row }">
                <span :class="{ bad: row.rejectedQty > 0 }">{{ formatQty(row.rejectedQty) }}</span>
              </template>
            </el-table-column>
            <el-table-column label="已退" width="64" align="right">
              <template #default="{ row }">{{ formatQty(row.returnedQty) }}</template>
            </el-table-column>
            <el-table-column label="待退" width="64" align="right">
              <template #default="{ row }">
                <span :class="{ pending: row.pendingReturnQty > 0 }">
                  {{ formatQty(row.pendingReturnQty) }}
                </span>
              </template>
            </el-table-column>
            <el-table-column label="单价" width="84" align="right">
              <template #default="{ row }">
                <span :class="{ muted: row.unitPrice == null }">{{ formatMoney(row.unitPrice) }}</span>
              </template>
            </el-table-column>
            <el-table-column label="金额（入库 / 拒收）" width="132" align="right">
              <template #default="{ row }">
                <div :class="{ muted: row.receivedAmount == null }">
                  {{ formatMoney(row.receivedAmount) }}
                </div>
                <div
                  v-if="Number(row.rejectedAmount ?? 0) > 0"
                  class="sub-line cost-missing"
                >
                  拒 {{ formatMoney(row.rejectedAmount) }}
                </div>
              </template>
            </el-table-column>
          </el-table>
          <div class="pager">
            <el-pagination
              v-model:current-page="pageNo"
              v-model:page-size="pageSize"
              :total="total"
              :page-sizes="[10, 20, 50]"
              layout="total, sizes, prev, pager, next"
              @change="load"
            />
          </div>
        </div>

        <p class="drawer-tip">
          明细与汇总同源（都按<strong>到货时间</strong>归集）。「已退 / 已占」是已开退货单占用的件数
          （含还没确认的），所以<strong>已退 + 待退 = 拒收</strong
          >；<strong>待退是查询时刻的实时余额</strong>，
          跨月确认退货会让上期数字变化。金额按<strong>入库件数（合格 + 让步）× 生成时快照成本价</strong>
          计算，缺价行不给 0、也不计入合计；退货是拒收件，<strong>不冲减入库金额</strong>。
          对账不改库存、不改单据，退货交接请线下完成。
        </p>
      </template>
    </div>
    <template #footer>
      <div class="drawer-footer">
        <el-button @click="onVisible(false)">关闭</el-button>
      </div>
    </template>
  </el-drawer>
</template>

<script setup lang="ts">
import { ref, watch } from 'vue'
import { ElMessage } from 'element-plus'
import { Search } from '@element-plus/icons-vue'
import {
  adminSupplierReconcileDetail,
  type SupplierReconcileDetailRow,
  type SupplierReconcileRow,
} from '../api'
import { formatMoney } from '../utils/purchaseAmount'
import { formatDateTime } from '../utils/settlement'
import { formatQty, rejectRateText, supplierParamOf } from '../utils/supplierReconcile'

const props = defineProps<{
  modelValue: boolean
  supplier: SupplierReconcileRow | null
  from: string
  to: string
}>()
const emit = defineEmits<{ (e: 'update:modelValue', value: boolean): void }>()

const records = ref<SupplierReconcileDetailRow[]>([])
const total = ref(0)
const pageNo = ref(1)
const pageSize = ref(10)
const skuNo = ref('')
const loading = ref(false)

function onVisible(value: boolean) {
  emit('update:modelValue', value)
}

async function load() {
  if (!props.supplier) return
  loading.value = true
  try {
    const data = await adminSupplierReconcileDetail({
      from: props.from,
      to: props.to,
      // 未指定供应商在接口里是 0（不是「全部」），不能拿 ?? undefined 抹掉
      supplierId: supplierParamOf(props.supplier.supplierId),
      skuNo: skuNo.value.trim() || undefined,
      pageNo: pageNo.value,
      pageSize: pageSize.value,
    })
    records.value = Array.isArray(data.records) ? data.records : []
    total.value = Number(data.total ?? 0)
  } catch (e) {
    ElMessage.error(e instanceof Error ? e.message : '加载对账明细失败')
  } finally {
    loading.value = false
  }
}

function reload() {
  pageNo.value = 1
  load()
}

watch(
  () => [props.modelValue, props.supplier, props.from, props.to] as const,
  ([visible]) => {
    if (!visible) return
    skuNo.value = ''
    pageNo.value = 1
    load()
  },
)
</script>

<style scoped>
.drawer-body {
  padding: 0 4px;
}
.detail-head {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: 12px;
  margin-bottom: 12px;
}
.detail-name {
  font-size: 18px;
  font-weight: 700;
  color: #111827;
}
.detail-desc {
  margin-bottom: 16px;
}
.line-block {
  padding-top: 12px;
  border-top: 1px dashed rgba(17, 24, 39, 0.1);
}
.line-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  margin-bottom: 8px;
}
.line-head h4 {
  margin: 0;
  font-size: 13px;
  font-weight: 700;
  color: #111827;
}
.line-tools {
  display: flex;
  align-items: center;
  gap: 8px;
}
.sku-input {
  width: 180px;
}
.pager {
  display: flex;
  justify-content: flex-end;
  padding-top: 14px;
}
.sub-line {
  font-size: 11px;
  line-height: 1.5;
  margin-top: 2px;
}
.muted {
  color: #9ca3af;
  font-size: 12px;
}
.bad {
  color: #dc2626;
  font-weight: 650;
}
.pending {
  color: #d97706;
  font-weight: 650;
}
.cost-missing {
  color: #b45309;
}
.drawer-tip {
  margin: 14px 0 0;
  padding: 10px 12px;
  border-radius: 10px;
  background: #f8fafc;
  font-size: 12px;
  color: #6b7280;
  line-height: 1.6;
}
.drawer-footer {
  display: flex;
  justify-content: flex-end;
  gap: 10px;
}
</style>
