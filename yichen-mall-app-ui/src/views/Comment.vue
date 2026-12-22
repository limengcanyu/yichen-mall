<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { showToast } from 'vant'
import {
  api,
  commentReward,
  orderCommentState,
  submitComment,
  uploadCommentImage,
  type CommentRewardView,
} from '../api'
import { imageBonusText, rewardTip, rewardToastText } from '../utils/commentReward'

const route = useRoute()
const router = useRouter()
const orderId = route.params.orderId as string

const order = ref<any>(null)
const states = ref<any[]>([])
const selectedItem = ref<number | null>(null)
const score = ref(5)
const content = ref('')
const anonymous = ref(false)
const fileList = ref<any[]>([])
const submitting = ref(false)
/** 评价奖励规则（M33）：拿不到就静默不显示提示，不影响评价流程 */
const reward = ref<CommentRewardView | null>(null)
const rewardTipText = computed(() => rewardTip(reward.value))
const imageBonus = computed(() => imageBonusText(reward.value))

/** 可评价的明细（已评过的不再展示） */
const pending = computed(() => states.value.filter(s => !s.commented))
const allCommented = computed(() => states.value.length > 0 && pending.value.length === 0)

function itemOf(orderItemId: number) {
  return order.value?.items?.find((it: any) => it.id === orderItemId)
}

async function load() {
  order.value = await api.get(`/orders/${orderId}`)
  states.value = await orderCommentState(orderId)
  // 规则接口失败不该挡住评价，静默降级为「不显示奖励提示」
  commentReward()
    .then(data => {
      reward.value = data ?? null
    })
    .catch(() => {
      reward.value = null
    })
  if (pending.value.length === 1) {
    selectedItem.value = pending.value[0].orderItemId
  }
}

async function afterRead(item: any) {
  const items = Array.isArray(item) ? item : [item]
  for (const it of items) {
    it.status = 'uploading'
    it.message = '上传中'
    try {
      it.url = await uploadCommentImage(it.file)
      it.status = 'done'
      it.message = ''
    } catch {
      it.status = 'failed'
      it.message = '上传失败'
    }
  }
}

async function submit() {
  if (!selectedItem.value) return showToast('请选择要评价的商品')
  if (!score.value) return showToast('请先打分')
  const images = fileList.value.filter(f => f.status === 'done' && f.url).map(f => f.url)
  submitting.value = true
  try {
    const created = await submitComment({
      orderItemId: selectedItem.value,
      score: score.value,
      content: content.value.trim() || undefined,
      images,
      anonymous: anonymous.value,
    })
    showToast(rewardToastText(created?.rewardPoints))
    router.replace(`/order/${orderId}`)
  } finally {
    submitting.value = false
  }
}

onMounted(load)
</script>

<template>
  <div class="page comment-page">
    <van-nav-bar title="发表评价" left-arrow @click-left="router.back()" />

    <div v-if="allCommented" class="done-tip">
      <van-icon name="passed" size="46" color="#12b76a" />
      <div style="margin-top: 12px">该订单商品都已评价</div>
      <van-button
        size="small"
        round
        plain
        type="primary"
        style="margin-top: 16px"
        @click="router.back()"
        >返回订单</van-button
      >
    </div>

    <template v-else>
      <div v-if="rewardTipText" class="reward-tip">
        <van-icon name="gold-coin-o" size="16" />
        <span>{{ rewardTipText }}</span>
      </div>

      <div class="card">
        <div class="card-title">选择商品</div>
        <div
          v-for="it in pending"
          :key="it.orderItemId"
          class="pick-item"
          :class="{ active: selectedItem === it.orderItemId }"
          @click="selectedItem = it.orderItemId"
        >
          <div class="pick-cover">
            <img
              v-if="itemOf(it.orderItemId)?.mainImage"
              :src="itemOf(it.orderItemId).mainImage"
              alt=""
            />
            <div v-else class="goods-img">{{ it.skuName?.slice(0, 1) }}</div>
          </div>
          <div class="pick-info">
            <div class="pick-name">
              {{ itemOf(it.orderItemId)?.spuName || it.skuName }}
            </div>
            <div class="muted pick-sku">{{ it.skuName }}</div>
          </div>
          <van-icon
            :name="selectedItem === it.orderItemId ? 'checked' : 'circle'"
            :color="selectedItem === it.orderItemId ? '#4f46e5' : '#c4c8d4'"
            size="18"
          />
        </div>
      </div>

      <div class="card">
        <div class="card-title">商品评分</div>
        <div class="rate-row">
          <van-rate v-model="score" size="26" color="#ffb400" void-color="#e6e8f0" :gutter="10" />
          <span class="rate-text">{{ ['很差', '一般', '还行', '满意', '超赞'][score - 1] }}</span>
        </div>
        <van-field
          v-model="content"
          type="textarea"
          rows="3"
          maxlength="500"
          show-word-limit
          placeholder="说说商品哪里好、哪里一般，帮助更多人做选择～"
          class="content-field"
        />
      </div>

      <div class="card">
        <div class="card-title">
          上传图片（选填，最多 3 张）
          <span v-if="imageBonus" class="image-bonus">{{ imageBonus }}</span>
        </div>
        <van-uploader
          v-model="fileList"
          :max-count="3"
          :after-read="afterRead"
          accept="image/*"
          upload-text="上传买家秀"
        />
      </div>

      <div class="card row-between">
        <span>匿名评价</span>
        <van-switch v-model="anonymous" size="20px" />
      </div>

      <!-- 沉浸式页不放底部条，直接在内容尾部提交 -->
      <div class="submit-wrap">
        <van-button
          type="primary"
          block
          round
          :loading="submitting"
          :disabled="!selectedItem"
          @click="submit"
          >提交评价</van-button
        >
      </div>
    </template>
  </div>
</template>

<style scoped>
.comment-page {
  padding-bottom: 24px;
}
.card {
  background: #fff;
  margin: 10px 12px 0;
  border-radius: 12px;
  padding: 14px;
}
.card-title {
  font-size: 14px;
  font-weight: 700;
  margin-bottom: 10px;
}
.pick-item {
  display: flex;
  align-items: center;
  gap: 10px;
  padding: 8px;
  border-radius: 10px;
  border: 1px solid transparent;
}
.pick-item.active {
  border-color: var(--brand);
  background: var(--brand-light);
}
.pick-cover {
  width: 52px;
  height: 52px;
  border-radius: 8px;
  overflow: hidden;
  flex-shrink: 0;
}
.pick-cover img {
  width: 100%;
  height: 100%;
  object-fit: cover;
}
.pick-info {
  flex: 1;
  min-width: 0;
}
.pick-name {
  font-size: 13px;
  font-weight: 600;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.pick-sku {
  font-size: 11px;
  margin-top: 3px;
}
.rate-row {
  display: flex;
  align-items: center;
  gap: 12px;
  padding: 4px 0 12px;
}
.rate-text {
  font-size: 13px;
  color: #ffb400;
  font-weight: 600;
}
.content-field {
  background: #f7f8fc;
  border-radius: 10px;
  padding: 8px 10px;
}
.row-between {
  display: flex;
  align-items: center;
  justify-content: space-between;
  font-size: 14px;
}
.submit-wrap {
  margin: 18px 12px 0;
}
.reward-tip {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 6px;
  margin: 10px 12px 0;
  padding: 9px 12px;
  border-radius: 12px;
  background: linear-gradient(135deg, #fff7e6, #fff1d6);
  color: #b45309;
  font-size: 12px;
  font-weight: 600;
}
.image-bonus {
  margin-left: 6px;
  padding: 1px 7px;
  border-radius: 999px;
  background: #fff7e6;
  color: #d97706;
  font-size: 11px;
  font-weight: 600;
  vertical-align: 1px;
}
.done-tip {
  margin-top: 80px;
  text-align: center;
  font-size: 14px;
  color: #5a6072;
}
</style>
