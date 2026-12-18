<template>
  <div class="yc-fade">
    <div class="yc-page-head">
      <div>
        <h1>评价管理</h1>
        <p>审核买家评价、回复用户反馈，隐藏后商品评分会同步重算</p>
      </div>
      <el-button :icon="Refresh" :loading="loading" @click="load">刷新</el-button>
    </div>

    <div class="yc-card">
      <div class="yc-card-head comment-head">
        <div class="filters">
          <el-radio-group v-model="query.status" @change="onFilterChange">
            <el-radio-button :value="-1">全部</el-radio-button>
            <el-radio-button :value="1">显示中</el-radio-button>
            <el-radio-button :value="2">已隐藏</el-radio-button>
          </el-radio-group>
          <el-input
            v-model="query.keyword"
            placeholder="搜索评价内容 / 昵称 / 商品名"
            clearable
            class="search-input"
            :prefix-icon="Search"
            @keyup.enter="onFilterChange"
            @clear="onFilterChange"
          />
        </div>
        <span class="head-note">共 {{ total }} 条</span>
      </div>

      <div class="table-body">
        <el-table v-loading="loading" :data="records">
          <el-table-column label="商品" min-width="230">
            <template #default="{ row }">
              <div class="goods-cell">
                <div class="goods-thumb">
                  <!-- 演示商品的图是 H5 容器内的 /goods/*.svg，管理端拿不到时退化为首字占位 -->
                  <img
                    v-if="row.spuImage && !badThumbs[row.spuImage]"
                    :src="row.spuImage"
                    :alt="row.spuName"
                    @error="badThumbs[row.spuImage] = true"
                  />
                  <span v-else class="thumb-fallback">{{ (row.spuName || '易').slice(0, 1) }}</span>
                </div>
                <div class="goods-meta">
                  <span class="goods-name">{{ row.spuName }}</span>
                  <small class="yc-mono">订单 #{{ row.orderId }}</small>
                </div>
              </div>
            </template>
          </el-table-column>

          <el-table-column label="评价" min-width="320">
            <template #default="{ row }">
              <div class="comment-cell">
                <el-rate :model-value="row.score" disabled size="small" />
                <p class="content">{{ row.content || '（仅评分，未填写内容）' }}</p>
                <div v-if="row.images?.length" class="thumbs">
                  <el-image
                    v-for="(img, i) in row.images"
                    :key="i"
                    :src="img"
                    :preview-src-list="row.images"
                    :initial-index="Number(i)"
                    fit="cover"
                    preview-teleported
                    class="thumb"
                  >
                    <template #error><div class="thumb-err">图</div></template>
                  </el-image>
                </div>
                <div v-if="row.reply" class="reply-line">商家回复：{{ row.reply }}</div>
              </div>
            </template>
          </el-table-column>

          <el-table-column label="买家" width="130">
            <template #default="{ row }">
              <div class="buyer-cell">
                <span :class="{ muted: row.nickname === '匿名用户' }">{{ row.nickname }}</span>
                <small v-if="row.anonymous" class="tag-anon">匿名</small>
              </div>
            </template>
          </el-table-column>

          <el-table-column label="状态" width="100">
            <template #default="{ row }">
              <el-tag :type="row.status === 1 ? 'success' : 'info'" effect="light" round>
                {{ row.status === 1 ? '显示中' : '已隐藏' }}
              </el-tag>
            </template>
          </el-table-column>

          <el-table-column label="时间" min-width="160">
            <template #default="{ row }">
              <span class="muted">{{ (row.createdAt || '').replace('T', ' ') }}</span>
            </template>
          </el-table-column>

          <el-table-column label="操作" width="170" align="right">
            <template #default="{ row }">
              <el-button link type="primary" :icon="ChatLineSquare" @click="openReply(row)"
                >回复</el-button
              >
              <el-button
                link
                :type="row.status === 1 ? 'warning' : 'success'"
                :icon="row.status === 1 ? Hide : View"
                @click="toggle(row)"
                >{{ row.status === 1 ? '隐藏' : '显示' }}</el-button
              >
            </template>
          </el-table-column>
        </el-table>

        <div v-if="!loading && records.length === 0" class="empty-state">
          <el-icon><ChatDotRound /></el-icon>
          <p>暂无评价</p>
        </div>

        <div class="pager">
          <el-pagination
            v-model:current-page="query.pageNo"
            background
            layout="total, prev, pager, next"
            :total="total"
            :page-size="query.pageSize"
            @current-change="load"
          />
        </div>
      </div>
    </div>

    <el-dialog v-model="replyVisible" title="回复评价" width="520px">
      <div v-if="current" class="reply-quote">
        <el-rate :model-value="current.score" disabled size="small" />
        <p>{{ current.content || '（仅评分）' }}</p>
        <small class="muted">—— {{ current.nickname }}</small>
      </div>
      <el-input
        v-model="replyText"
        type="textarea"
        :rows="4"
        maxlength="500"
        show-word-limit
        placeholder="回复会展示在买家评价下方，语气友善一点更容易获得好感～"
      />
      <template #footer>
        <el-button @click="replyVisible = false">取消</el-button>
        <el-button type="primary" :loading="saving" @click="submitReply">提交回复</el-button>
      </template>
    </el-dialog>
  </div>
</template>

<script setup lang="ts">
import { onMounted, reactive, ref } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { ChatDotRound, ChatLineSquare, Hide, Refresh, Search, View } from '@element-plus/icons-vue'
import { api } from '../api'

const loading = ref(false)
const saving = ref(false)
const records = ref<any[]>([])
const total = ref(0)
const query = reactive({ pageNo: 1, pageSize: 10, status: -1 as number, keyword: '' })

const replyVisible = ref(false)
const replyText = ref('')
const current = ref<any>(null)
/** 加载失败的缩略图（相对路径的演示图在管理端不可达） */
const badThumbs = ref<Record<string, boolean>>({})

async function load() {
  loading.value = true
  try {
    const params: Record<string, unknown> = {
      pageNo: query.pageNo,
      pageSize: query.pageSize,
    }
    if (query.status !== -1) params.status = query.status
    if (query.keyword.trim()) params.keyword = query.keyword.trim()
    const data: any = await api.get('/admin/comments', { params })
    records.value = data?.records || []
    total.value = data?.total || 0
  } finally {
    loading.value = false
  }
}

function onFilterChange() {
  query.pageNo = 1
  load()
}

async function toggle(row: any) {
  const hiding = row.status === 1
  try {
    await ElMessageBox.confirm(
      hiding
        ? '隐藏后该评价不再展示，且商品评分会重新计算，确定隐藏？'
        : '重新显示该评价，商品评分会一并恢复，确定？',
      hiding ? '隐藏评价' : '显示评价',
      { type: 'warning' },
    )
  } catch {
    return
  }
  await api.put(`/admin/comments/${row.id}/status`, { status: hiding ? 2 : 1 })
  ElMessage.success(hiding ? '已隐藏' : '已显示')
  load()
}

function openReply(row: any) {
  current.value = row
  replyText.value = row.reply || ''
  replyVisible.value = true
}

async function submitReply() {
  if (!replyText.value.trim()) {
    ElMessage.warning('回复内容不能为空')
    return
  }
  saving.value = true
  try {
    await api.put(`/admin/comments/${current.value.id}/reply`, { reply: replyText.value.trim() })
    ElMessage.success('回复成功')
    replyVisible.value = false
    load()
  } finally {
    saving.value = false
  }
}

onMounted(load)
</script>

<style scoped>
.comment-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 16px;
  flex-wrap: wrap;
}
.filters {
  display: flex;
  align-items: center;
  gap: 12px;
  flex-wrap: wrap;
}
.search-input {
  width: 260px;
}
.head-note {
  font-size: 12px;
  color: #9ca3af;
}
.goods-cell {
  display: flex;
  align-items: center;
  gap: 10px;
}
.goods-thumb {
  width: 42px;
  height: 42px;
  border-radius: 9px;
  overflow: hidden;
  flex-shrink: 0;
  background: #f3f4f8;
  display: grid;
  place-items: center;
}
.goods-thumb img {
  width: 100%;
  height: 100%;
  object-fit: cover;
}
.thumb-err {
  display: grid;
  place-items: center;
  width: 100%;
  height: 100%;
  font-size: 11px;
  color: #b6bccd;
  background: #f3f4f8;
}
.thumb-fallback {
  font-size: 16px;
  font-weight: 700;
  color: #a5adcb;
}
.goods-meta {
  display: flex;
  flex-direction: column;
  gap: 2px;
  min-width: 0;
}
.goods-name {
  font-size: 13px;
  font-weight: 600;
  color: #111827;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.goods-meta small {
  font-size: 11px;
  color: #9ca3af;
}
.comment-cell {
  display: flex;
  flex-direction: column;
  gap: 5px;
}
.content {
  margin: 0;
  font-size: 13px;
  line-height: 1.6;
  color: #4b5563;
  word-break: break-word;
}
.thumbs {
  display: flex;
  gap: 6px;
}
.thumb {
  width: 46px;
  height: 46px;
  border-radius: 7px;
  cursor: zoom-in;
}
.reply-line {
  font-size: 12px;
  color: #4f46e5;
  background: #eef0ff;
  border-radius: 7px;
  padding: 5px 8px;
  line-height: 1.5;
}
.buyer-cell {
  display: flex;
  align-items: center;
  gap: 6px;
  font-size: 13px;
}
.tag-anon {
  font-size: 10px;
  color: #9ca3af;
  border: 1px solid #e5e7eb;
  border-radius: 6px;
  padding: 0 4px;
}
.reply-quote {
  background: #f7f8fc;
  border-radius: 10px;
  padding: 10px 12px;
  margin-bottom: 12px;
}
.reply-quote p {
  margin: 6px 0 4px;
  font-size: 13px;
  color: #4b5563;
  line-height: 1.6;
}
</style>
