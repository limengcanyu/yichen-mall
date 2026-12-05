<template>
  <el-card>
    <template #header>
      <div style="display: flex; gap: 12px; align-items: center">
        <span>订单状态</span>
        <el-select v-model="query.status" placeholder="全部" clearable style="width: 140px" @change="load">
          <el-option v-for="(label, code) in STATUS_LABEL" :key="code" :label="label" :value="Number(code)" />
        </el-select>
        <el-button type="primary" @click="load">查询</el-button>
      </div>
    </template>

    <el-table :data="records" v-loading="loading">
      <el-table-column prop="id" label="ID" width="70" />
      <el-table-column prop="orderNo" label="订单号" width="200" />
      <el-table-column prop="payAmount" label="实付金额(¥)" width="120" />
      <el-table-column label="状态" width="100">
        <template #default="{ row }">
          <el-tag :type="STATUS_TYPE[row.status]">{{ STATUS_LABEL[row.status] }}</el-tag>
        </template>
      </el-table-column>
      <el-table-column prop="createdAt" label="创建时间" width="180" />
      <el-table-column prop="payTime" label="支付时间" width="180" />
      <el-table-column label="操作" width="180">
        <template #default="{ row }">
          <el-button link type="primary" @click="openDetail(row.id)">详情</el-button>
          <el-button v-if="row.status === 1" link type="success" @click="doShip(row)">发货</el-button>
          <el-button v-if="row.status === 0" link type="danger" @click="doCancel(row)">取消</el-button>
        </template>
      </el-table-column>
    </el-table>

    <el-pagination
      style="margin-top: 16px; justify-content: flex-end"
      background
      layout="total, prev, pager, next"
      :total="total"
      :page-size="query.pageSize"
      v-model:current-page="query.pageNo"
      @current-change="load"
    />

    <el-dialog v-model="detailVisible" title="订单详情" width="720px">
      <el-descriptions :column="3" border v-if="detail">
        <el-descriptions-item label="订单号">{{ detail.orderNo }}</el-descriptions-item>
        <el-descriptions-item label="实付金额">¥{{ detail.payAmount }}</el-descriptions-item>
        <el-descriptions-item label="状态">{{ STATUS_LABEL[detail.status] }}</el-descriptions-item>
        <el-descriptions-item label="备注" :span="3">{{ detail.remark || '-' }}</el-descriptions-item>
      </el-descriptions>
      <el-table :data="detail?.items || []" style="margin-top: 12px">
        <el-table-column prop="skuId" label="SKU ID" width="80" />
        <el-table-column prop="skuName" label="商品规格" />
        <el-table-column prop="skuPrice" label="单价(¥)" />
        <el-table-column prop="quantity" label="数量" width="80" />
        <el-table-column prop="totalAmount" label="小计(¥)" />
      </el-table>
    </el-dialog>
  </el-card>
</template>

<script setup lang="ts">
import { onMounted, reactive, ref } from 'vue'
import { ElMessageBox } from 'element-plus'
import { api } from '../api'

const STATUS_LABEL: Record<number, string> = {
  0: '待支付', 1: '已支付', 2: '已发货', 3: '已完成', 4: '已取消',
}
const STATUS_TYPE: Record<number, string> = {
  0: 'warning', 1: 'primary', 2: 'primary', 3: 'success', 4: 'info',
}

const records = ref<any[]>([])
const total = ref(0)
const loading = ref(false)
const query = reactive({ pageNo: 1, pageSize: 10, status: undefined as number | undefined })

const detailVisible = ref(false)
const detail = ref<any>(null)

async function load() {
  loading.value = true
  try {
    const data: any = await api.get('/orders', {
      params: { pageNo: query.pageNo, pageSize: query.pageSize, status: query.status },
    })
    records.value = data.records
    total.value = Number(data.total)
  } finally {
    loading.value = false
  }
}

async function openDetail(id: number) {
  detail.value = await api.get(`/orders/${id}`)
  detailVisible.value = true
}

async function doShip(row: any) {
  await ElMessageBox.confirm(`订单 ${row.orderNo} 确认发货？`, '提示', { type: 'warning' })
  await api.put(`/admin/orders/${row.id}/ship`)
  await load()
}

async function doCancel(row: any) {
  await ElMessageBox.confirm(`订单 ${row.orderNo} 确认取消？库存将回补。`, '提示', { type: 'warning' })
  await api.put(`/orders/${row.id}/cancel`)
  await load()
}

onMounted(load)
</script>
