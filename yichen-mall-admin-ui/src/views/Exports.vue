<template>
  <div class="yc-fade">
    <div class="yc-page-head">
      <div>
        <h1>数据导出</h1>
        <p>导出当前筛选结果，单次上限 {{ MAX_EXPORT_ROWS }} 行；CSV 带 UTF-8 BOM，Excel / WPS 双击可直接打开</p>
      </div>
      <div class="head-actions">
        <el-button :icon="RefreshLeft" @click="resetForm">重置条件</el-button>
      </div>
    </div>

    <!-- 报表选择 -->
    <div class="report-grid">
      <button
        v-for="item in EXPORT_REPORTS"
        :key="item.key"
        type="button"
        class="report-card"
        :class="{ active: item.key === report.key }"
        @click="pick(item)"
      >
        <span class="report-head">
          <span class="report-title">{{ item.title }}</span>
          <span class="report-cols">{{ item.columnCount }} 列</span>
        </span>
        <span class="report-desc">{{ item.desc }}</span>
      </button>
    </div>

    <!-- 筛选与导出 -->
    <div class="yc-card export-panel">
      <div class="yc-card-head">
        <h3>{{ report.title }}导出</h3>
        <span class="head-note">当前条件：{{ summary }}</span>
      </div>

      <div class="form-block">
        <div class="field">
          <label>状态</label>
          <el-select v-model="form.status" clearable placeholder="全部状态">
            <el-option
              v-for="(label, code) in report.statusLabels"
              :key="code"
              :label="label"
              :value="String(code)"
            />
          </el-select>
        </div>
        <div v-if="report.hasOrderNo" class="field">
          <label>订单号</label>
          <el-input v-model="form.orderNo" placeholder="模糊匹配，可留空" clearable />
        </div>
        <div class="field">
          <label>{{ report.key === 'orders' ? '下单日期从' : '结算开始日期从' }}</label>
          <el-date-picker
            v-model="form.from"
            type="date"
            value-format="YYYY-MM-DD"
            placeholder="不限"
            :clearable="true"
          />
        </div>
        <div class="field">
          <label>{{ report.key === 'orders' ? '下单日期到' : '结算开始日期到' }}</label>
          <el-date-picker
            v-model="form.to"
            type="date"
            value-format="YYYY-MM-DD"
            placeholder="不限"
            :clearable="true"
          />
        </div>
      </div>

      <div class="export-foot">
        <span class="hint">
          导出的是筛选后的全部记录（不含分页）；超过 {{ MAX_EXPORT_ROWS }} 行会提示缩小范围，不会截断
        </span>
        <el-button type="primary" :icon="Download" :loading="exporting" @click="doExport">
          导出 CSV
        </el-button>
      </div>
    </div>

    <!-- 列说明 -->
    <div class="yc-card tips-card">
      <div class="yc-card-head">
        <h3>这张表包含什么</h3>
        <span class="head-note">列名与后端导出一致，改动会同步到本页</span>
      </div>
      <ul class="tip-list">
        <li v-for="(tip, index) in report.tips" :key="index">{{ tip }}</li>
      </ul>
    </div>
  </div>
</template>

<script setup lang="ts">
import { computed, reactive, ref } from 'vue'
import { ElMessage } from 'element-plus'
import { Download, RefreshLeft } from '@element-plus/icons-vue'
import { exportOrdersCsv, exportSettlementsCsv } from '../api'
import { saveBlob } from '../utils/csvExport'
import {
  EXPORT_REPORTS,
  MAX_EXPORT_ROWS,
  buildQuery,
  emptyFilters,
  fallbackCsvName,
  filterSummary,
  validateFilters,
  type ExportFilters,
  type ExportReportMeta,
} from '../utils/exportCenter'

/** 表单里 status 用字符串存（清空后是 ''），提交时再转成 number | null。 */
const form = reactive({ status: '', orderNo: '', from: '', to: '' })
const report = ref<ExportReportMeta>(EXPORT_REPORTS[0])
const exporting = ref(false)

const currentFilters = computed<ExportFilters>(() => ({
  status: form.status === '' ? null : Number(form.status),
  orderNo: form.orderNo,
  from: form.from,
  to: form.to,
}))

const summary = computed(() => filterSummary(report.value, currentFilters.value))

function pick(item: ExportReportMeta) {
  if (item.key === report.value.key) {
    return
  }
  report.value = item
  // 状态码含义两张表不同，切换时必须清掉，订单号结算单也不适用
  form.status = ''
  form.orderNo = ''
}

function resetForm() {
  const empty = emptyFilters()
  form.status = empty.status === null ? '' : String(empty.status)
  form.orderNo = empty.orderNo
  form.from = empty.from
  form.to = empty.to
}

async function doExport() {
  if (exporting.value) {
    return
  }
  const filters = currentFilters.value
  const invalid = validateFilters(filters)
  if (invalid) {
    ElMessage.warning(invalid)
    return
  }
  const params = buildQuery(report.value, filters)
  exporting.value = true
  try {
    const file =
      report.value.key === 'orders'
        ? await exportOrdersCsv(params)
        : await exportSettlementsCsv(params)
    const name = file.fileName || fallbackCsvName(report.value)
    saveBlob(file.blob, name)
    ElMessage.success(`已导出 ${name}`)
  } catch (error) {
    // 后端业务错误（超行数上限、日期倒挂）是 HTTP 200 + JSON，这里拿到的是 msg
    ElMessage.error(error instanceof Error ? error.message : '导出失败，请稍后再试')
  } finally {
    exporting.value = false
  }
}
</script>

<style scoped>
.report-grid {
  display: grid;
  grid-template-columns: repeat(auto-fit, minmax(320px, 1fr));
  gap: 14px;
  margin-bottom: 16px;
}
.report-card {
  display: flex;
  flex-direction: column;
  gap: 8px;
  padding: 16px 18px;
  text-align: left;
  border-radius: 14px;
  border: 1px solid var(--yc-border);
  background: #fff;
  cursor: pointer;
  transition: border-color 0.15s ease, box-shadow 0.15s ease, transform 0.15s ease;
}
.report-card:hover {
  transform: translateY(-1px);
  box-shadow: var(--yc-shadow);
}
.report-card.active {
  border-color: var(--yc-primary);
  box-shadow: 0 0 0 3px rgba(79, 70, 229, 0.08);
}
.report-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
}
.report-title {
  font-size: 15px;
  font-weight: 600;
  color: var(--yc-ink);
}
.report-card.active .report-title {
  color: var(--yc-primary-dark);
}
.report-cols {
  font-size: 12px;
  color: var(--yc-muted);
  padding: 2px 8px;
  border-radius: 999px;
  background: var(--yc-bg);
}
.report-desc {
  font-size: 12.5px;
  line-height: 1.6;
  color: var(--yc-muted);
}

.export-panel {
  padding: 18px;
  margin-bottom: 16px;
}
.form-block {
  display: grid;
  grid-template-columns: repeat(auto-fit, minmax(220px, 1fr));
  gap: 14px;
  margin: 4px 0 18px;
}
.field {
  display: flex;
  flex-direction: column;
  gap: 6px;
}
.field label {
  font-size: 12px;
  color: var(--yc-muted);
}
.export-foot {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 16px;
  padding-top: 14px;
  border-top: 1px dashed var(--yc-border);
}
.hint {
  font-size: 12.5px;
  color: var(--yc-muted);
  line-height: 1.6;
}

.tips-card {
  padding: 18px;
}
.tip-list {
  margin: 6px 0 0;
  padding-left: 18px;
  display: flex;
  flex-direction: column;
  gap: 6px;
  font-size: 12.5px;
  line-height: 1.7;
  color: var(--yc-muted);
}
</style>
