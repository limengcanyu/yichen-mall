<script setup lang="ts">
import { computed, onMounted, onUnmounted, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { showConfirmDialog, showImagePreview, showToast } from 'vant'
import {
  addFavorite,
  api,
  askConsult,
  favoriteStatus,
  isMember,
  recordFootprint,
  removeFavorite,
  spuCommentSummary,
  spuComments,
  spuConsults,
  type CommentSummary,
  type PublicConsult,
  type SpuComment,
} from '../api'
import { addToCart } from '../stores/cart'
import {
  COMMENT_FILTER_TABS,
  countBadge,
  emptyCommentHint,
  filterCounts,
  normalizeCommentFilter,
  type CommentFilter,
} from '../utils/commentFilter'
import { favoriteButtonText, favoriteToast } from '../utils/favorite'
import { countdownText, endingSoon, hasDiscount, savingLabel } from '../utils/flashSale'
import {
  detailGalleryOf,
  firstCharOf,
  galleryCountText,
  galleryOf,
} from '../utils/goodsGallery'
import { formatPrice } from '../utils/money'
import {
  askButtonHint,
  askIssue,
  consultCountText,
  consultTime,
  publicEmptyHint,
  replyPreview,
} from '../utils/consult'

const route = useRoute()
const router = useRouter()
const spuId = String(route.params.id)
const goods = ref<any>(null)
const skuId = ref<number | null>(null)
const quantity = ref(1)
const showSku = ref(false)
/** 按 URL 记忆取不到的图：轮播里某张挂了只该那一张切占位，不能整块塌掉 */
const brokenImages = ref<Record<string, boolean>>({})
/** 当前轮播下标，用于右下角「2/5」角标 */
const swipeIndex = ref(0)
const favorited = ref(false)
const favoriteBusy = ref(false)

const summary = ref<CommentSummary>({
  total: 0,
  score: 0,
  withImage: 0,
  positiveRate: 0,
  distribution: {},
})
const comments = ref<SpuComment[]>([])
/** 评价筛选胶囊：全部 / 有图 / 好评 / 差评 */
const commentFilter = ref<CommentFilter>('all')
const pageNo = ref(1)
const hasMore = ref(false)
const loadingComments = ref(false)
/** 详情页「问大家」：只显示商家已回复的前 3 条，total 用于计数 */
const consults = ref<PublicConsult[]>([])
const consultTotal = ref(0)
const showAsk = ref(false)
const askText = ref('')
const askBusy = ref(false)

/** 顶部轮播：相册优先，无相册回退主图单张（M49） */
const gallery = computed(() => galleryOf(goods.value?.mainImage, goods.value?.images))
/** 商品详情区竖排长图：详情图优先，无则回退主图 */
const detailGallery = computed(() =>
  detailGalleryOf(goods.value?.mainImage, goods.value?.detailImages),
)
const placeholderChar = computed(() => firstCharOf(goods.value?.name))

function previewAt(index: number) {
  const url = gallery.value[index]
  if (!url || brokenImages.value[url]) return
  showImagePreview({ images: gallery.value, startPosition: index })
}

const chosenSku = computed(() => goods.value?.skus?.find((s: any) => s.id === skuId.value))
/** 当前规格成交价与划线原价：SKU 带促销价时以它为准，否则回落到 SPU 最低价 */
const displayPrice = computed(() => chosenSku.value?.price ?? goods.value?.price)
const originPrice = computed(() => chosenSku.value?.originPrice ?? goods.value?.originalPrice)
const flashEnd = computed(() => chosenSku.value?.flashSaleEndTime)
const flashActive = computed(() => hasDiscount(originPrice.value, displayPrice.value))
const flashSaving = computed(() => savingLabel(originPrice.value, displayPrice.value))
/** 每秒推进一次的时钟，驱动倒计时文案 */
const now = ref(Date.now())
let clock: ReturnType<typeof setInterval> | null = null
const countdown = computed(() => (flashActive.value ? countdownText(flashEnd.value, now.value) : ''))
const flashUrgent = computed(() => flashActive.value && endingSoon(flashEnd.value, now.value))
const avgScore = computed(() => Number(goods.value?.score || summary.value.score || 0))
const commentCounts = computed(() => filterCounts(summary.value))
const filterTabs = COMMENT_FILTER_TABS

async function load() {
  try {
    goods.value = await api.get(`/mall/spus/${route.params.id}`)
    if (goods.value?.skus?.length) {
      skuId.value = goods.value.skus[0].id
    }
    loadComments(true)
    loadConsults()
    loadFavorite()
    reportFootprint()
  } catch {
    showToast('商品不存在或已下架')
  }
}

async function loadComments(reset = false) {
  if (loadingComments.value) return
  loadingComments.value = true
  try {
    if (reset) {
      pageNo.value = 1
      comments.value = []
      summary.value = await spuCommentSummary(spuId)
    }
    const data = await spuComments(spuId, pageNo.value, 5, commentFilter.value)
    comments.value = pageNo.value === 1 ? data.records : [...comments.value, ...data.records]
    hasMore.value = comments.value.length < data.total
  } catch {
    // 评价加载失败不影响主流程
  } finally {
    loadingComments.value = false
  }
}

async function loadMore() {
  pageNo.value += 1
  await loadComments()
}

/** 「问大家」：公开接口，失败不影响主流程（详情页仍可下单） */
async function loadConsults() {
  try {
    const data = await spuConsults(spuId, 1, 3)
    consults.value = data.records || []
    consultTotal.value = data.total || 0
  } catch {
    consults.value = []
    consultTotal.value = 0
  }
}

/** 未登录 / 游客先去登录：咨询只对会员开放（回复要发站内消息，游客没有收件人） */
function openAsk() {
  if (!isMember()) {
    showConfirmDialog({
      title: '登录会员后可咨询',
      message: '商家回复会发一条站内消息给你，游客身份收不到，先登录？',
      confirmButtonText: '去登录',
    })
      .then(() => router.push('/login'))
      .catch(() => {})
    return
  }
  showAsk.value = true
}

async function submitAsk() {
  const issue = askIssue(askText.value)
  if (issue) {
    showToast(issue)
    return
  }
  if (askBusy.value) return
  askBusy.value = true
  try {
    const result = await askConsult({
      spuId: Number(spuId),
      skuId: skuId.value,
      content: askText.value.trim(),
    })
    showAsk.value = false
    askText.value = ''
    showToast(`已提交（${result.consultNo}），商家回复后会通知你`)
    await loadConsults()
  } catch {
    /* 失败提示由拦截器统一给出（如「该商品还有待回复的咨询」） */
  } finally {
    askBusy.value = false
  }
}

/** 切换筛选胶囊：重复点当前项不重复请求，其余回到第一页重拉。 */
async function selectFilter(key: unknown) {
  const next = normalizeCommentFilter(key)
  if (next === commentFilter.value) return
  commentFilter.value = next
  await loadComments(true)
}

/** 会员才查收藏状态；游客不请求，避免 401 触发降级提示 */
async function loadFavorite() {
  if (!isMember()) return
  try {
    const data = await favoriteStatus(spuId)
    favorited.value = !!data?.favorited
  } catch {
    /* 收藏状态失败不影响浏览 */
  }
}

/** 足迹上报是 fire-and-forget：失败静默，不打断浏览 */
function reportFootprint() {
  if (!isMember()) return
  recordFootprint(spuId).catch(() => {})
}

async function toggleFavorite() {
  if (!isMember()) {
    showConfirmDialog({
      title: '登录后收藏',
      message: '收藏只对登录会员开放，现在去登录？',
      confirmButtonText: '去登录',
    })
      .then(() => router.push('/login'))
      .catch(() => {})
    return
  }
  if (favoriteBusy.value) return
  favoriteBusy.value = true
  try {
    const data = favorited.value ? await removeFavorite(spuId) : await addFavorite(spuId)
    favorited.value = !!data?.favorited
    showToast(favoriteToast(favorited.value))
  } catch {
    /* 失败提示已由拦截器统一 toast */
  } finally {
    favoriteBusy.value = false
  }
}

function preview(url: string) {
  showImagePreview([url])
}

function selectSku(id: number) {
  skuId.value = id
  showSku.value = false
}

async function doAddCart() {
  if (!skuId.value) return showToast('请选择规格')
  await addToCart(skuId.value, quantity.value)
  showToast('已加入购物车')
}

function buyNow() {
  if (!skuId.value) return showToast('请选择规格')
  sessionStorage.setItem('buyNow', JSON.stringify({ skuId: skuId.value, quantity: quantity.value }))
  router.push('/checkout')
}

onMounted(() => {
  load()
  clock = setInterval(() => (now.value = Date.now()), 1000)
})
onUnmounted(() => {
  if (clock) clearInterval(clock)
})
</script>

<template>
  <div v-if="goods" class="page detail">
    <van-nav-bar title="商品详情" left-arrow @click-left="router.back()" />
    <div v-if="gallery.length" class="cover">
      <van-swipe
        :show-indicators="false"
        @change="swipeIndex = $event"
      >
        <van-swipe-item v-for="(url, index) in gallery" :key="url + index">
          <img
            v-if="!brokenImages[url]"
            :src="url"
            :alt="goods.name"
            @error="brokenImages[url] = true"
            @click="previewAt(index)"
          />
          <div v-else class="goods-img cover-fallback">{{ placeholderChar }}</div>
        </van-swipe-item>
      </van-swipe>
      <div v-if="galleryCountText(swipeIndex, gallery.length)" class="cover-count">
        {{ galleryCountText(swipeIndex, gallery.length) }}
      </div>
    </div>
    <div v-else class="cover">
      <div class="goods-img cover-fallback">{{ placeholderChar }}</div>
    </div>

    <div class="price-block">
      <div class="price-line">
        <div class="price">
          <span class="price-symbol">¥</span
          ><span style="font-size: 28px">{{ formatPrice(displayPrice) }}</span>
        </div>
        <span v-if="flashActive" class="origin-price">¥{{ formatPrice(originPrice) }}</span>
        <span v-if="flashActive" class="flash-tag">限时折扣</span>
        <span v-if="flashSaving" class="flash-saving">{{ flashSaving }}</span>
      </div>
      <div v-if="flashActive" class="flash-count" :class="{ urgent: flashUrgent }">
        <van-icon name="underway-o" />
        {{ countdown }}
        <em v-if="chosenSku?.flashSaleName">{{ chosenSku.flashSaleName }}</em>
      </div>
      <div class="sold muted">
        已售 {{ goods.soldCount || 0 }} · {{ goods.skus?.length || 0 }} 个规格可选
      </div>
    </div>
    <div class="title-block">
      <div class="goods-title">{{ goods.name }}</div>
      <div class="goods-sub muted">{{ goods.subTitle }}</div>
    </div>

    <div class="rating-card">
      <div class="rating-score">
        <span class="score-num">{{ avgScore.toFixed(1) }}</span>
        <span class="score-unit">分</span>
      </div>
      <div class="rating-main">
        <van-rate
          :model-value="avgScore"
          readonly
          allow-half
          size="12"
          color="#ffb400"
          void-color="#e6e8f0"
        />
        <div class="rating-meta muted">
          {{ summary.total || goods.commentCount || 0 }} 条评价
          <template v-if="summary.total"> · 好评率 {{ summary.positiveRate }}%</template>
        </div>
      </div>
    </div>

    <div class="sku-select" @click="showSku = true">
      <span class="label">选择</span>
      <span class="value">{{ chosenSku?.name || '请选择规格' }}</span>
      <van-icon name="arrow" color="#c4c8d4" />
    </div>

    <div class="section-title">商品详情</div>
    <div class="desc">
      <p>{{ goods.subTitle || goods.name }}</p>
      <p>易宸商城精选好物，品质保障，放心购买。</p>
      <div v-if="detailGallery.length" class="desc-imgs">
        <template v-for="(url, index) in detailGallery" :key="url + index">
          <img
            v-if="!brokenImages[url]"
            :src="url"
            :alt="`${goods.name} 详情 ${index + 1}`"
            loading="lazy"
            @error="brokenImages[url] = true"
          />
          <!-- 单张加载失败只隐藏这一张，不占位（长图区的占位框会显得页尾有个空洞） -->
        </template>
      </div>
      <div v-else class="desc-empty">暂无详情图</div>
    </div>

    <div class="section-title consult-title">
      <span>{{ consultCountText(consultTotal) }}</span>
      <span class="consult-ask" @click="openAsk">{{ askButtonHint(isMember()) }}</span>
    </div>
    <div class="consults">
      <div v-for="(c, i) in consults" :key="i" class="consult">
        <div class="consult-meta">
          <span>{{ c.memberName }}</span>
          <span>{{ consultTime(c.repliedAt) }}</span>
        </div>
        <div class="consult-q">问：{{ c.question }}</div>
        <div class="consult-a">
          <span class="consult-who">商家回复</span>
          <div class="consult-reply">{{ replyPreview(c.replyContent, 80) }}</div>
        </div>
      </div>
      <div v-if="!consults.length" class="consults-empty">{{ publicEmptyHint(consultTotal) }}</div>
      <div v-if="consultTotal > consults.length" class="consults-more" @click="router.push('/consults')">
        查看全部 {{ consultTotal }} 条问答
        <van-icon name="arrow" size="12" />
      </div>
    </div>

    <div class="section-title comments-title">
      <span>买家评价（{{ summary.total || goods.commentCount || 0 }}）</span>
    </div>
    <div class="comment-filters">
      <button
        v-for="tab in filterTabs"
        :key="tab.key"
        type="button"
        class="filter-chip"
        :class="{ active: commentFilter === tab.key }"
        @click="selectFilter(tab.key)"
      >
        {{ tab.label }}
        <span v-if="countBadge(commentCounts[tab.key])" class="chip-count">{{
          countBadge(commentCounts[tab.key])
        }}</span>
      </button>
    </div>
    <div class="comments">
      <div v-for="c in comments" :key="c.id" class="comment">
        <div class="comment-head">
          <span class="nick">{{ c.nickname }}</span>
          <van-rate
            :model-value="c.score"
            readonly
            size="11"
            color="#ffb400"
            void-color="#e6e8f0"
          />
        </div>
        <div v-if="c.content" class="comment-content">{{ c.content }}</div>
        <div v-if="c.images?.length" class="comment-imgs">
          <img
            v-for="(img, i) in c.images"
            :key="i"
            :src="img"
            alt="买家秀"
            @click="preview(img)"
          />
        </div>
        <div v-if="c.reply" class="comment-reply">商家回复：{{ c.reply }}</div>
        <div class="comment-time muted">{{ (c.createdAt || '').replace('T', ' ') }}</div>
      </div>
      <div v-if="!comments.length" class="comments-empty">{{ emptyCommentHint(commentFilter) }}</div>
      <van-button
        v-if="hasMore"
        size="small"
        plain
        round
        block
        style="margin-top: 4px"
        :loading="loadingComments"
        @click="loadMore"
        >加载更多评价</van-button
      >
    </div>

    <div style="height: 70px"></div>
    <div class="action-bar">
      <div class="action-icon" :class="{ active: favorited }" @click="toggleFavorite">
        <van-icon :name="favorited ? 'like' : 'like-o'" size="20" />
        <span>{{ favoriteButtonText(favorited) }}</span>
      </div>
      <div class="action-icon" @click="router.push('/cart')">
        <van-icon name="cart-o" size="20" />
        <span>购物车</span>
      </div>
      <van-button type="warning" round class="btn-cart" @click="doAddCart">加入购物车</van-button>
      <van-button type="primary" round class="btn-buy" @click="buyNow">立即购买</van-button>
    </div>

    <van-popup v-model:show="showAsk" position="bottom" round>
      <div class="ask-popup">
        <div class="ask-popup-head">
          <strong>向商家提问</strong>
          <van-icon name="cross" size="18" @click="showAsk = false" />
        </div>
        <div class="ask-tip muted">
          问的是尺寸、型号、使用场景这类「这商品适不适合我」的问题；
          商家回复会在消息里通知你。同一商品同时只能有一条待回复。
        </div>
        <van-field
          v-model="askText"
          type="textarea"
          rows="4"
          maxlength="500"
          show-word-limit
          placeholder="例如：175cm / 65kg 穿 L 码会不会短？"
        />
        <van-button type="primary" round block :loading="askBusy" @click="submitAsk">
          提交问题
        </van-button>
      </div>
    </van-popup>

    <van-popup v-model:show="showSku" position="bottom" round>
      <div class="sku-popup">
        <div class="sku-popup-head">
          <div>
            <div class="sku-price-line">
              <div class="price">
                <span class="price-symbol">¥</span
                ><span style="font-size: 22px">{{ formatPrice(chosenSku?.price) }}</span>
              </div>
              <span
                v-if="hasDiscount(chosenSku?.originPrice, chosenSku?.price)"
                class="origin-price small"
                >¥{{ formatPrice(chosenSku?.originPrice) }}</span
              >
            </div>
            <div class="muted" style="font-size: 12px">库存 {{ chosenSku?.stock || 0 }} 件</div>
          </div>
          <van-icon name="cross" size="20" @click="showSku = false" />
        </div>
        <div class="sku-title">规格</div>
        <div class="sku-options">
          <div
            v-for="s in goods.skus"
            :key="s.id"
            class="sku-option"
            :class="{ active: s.id === skuId }"
            @click="selectSku(s.id)"
          >
            {{ s.name }}
          </div>
        </div>
        <div class="sku-quantity">
          <span>数量</span>
          <van-stepper v-model="quantity" :min="1" :max="chosenSku?.stock || 1" />
        </div>
        <van-button type="primary" block round @click="showSku = false">确定</van-button>
      </div>
    </van-popup>
  </div>
  <div v-else class="empty-tip">加载中...</div>
</template>

<style scoped>
.cover {
  position: relative;
  width: 100%;
  aspect-ratio: 1;
  background: #f0f1f7;
}
.cover img {
  width: 100%;
  height: 100%;
  object-fit: cover;
  display: block;
}
.cover-fallback {
  height: 100%;
  display: flex;
  align-items: center;
  justify-content: center;
  font-size: 60px;
  color: #c4c8d4;
}
.cover-count {
  position: absolute;
  right: 12px;
  bottom: 12px;
  padding: 2px 10px;
  border-radius: 999px;
  font-size: 11px;
  color: #fff;
  background: rgba(0, 0, 0, 0.42);
  backdrop-filter: blur(4px);
}
.price-line {
  display: flex;
  align-items: baseline;
  gap: 8px;
  flex-wrap: wrap;
}
.origin-price {
  color: #a3a8b8;
  font-size: 13px;
  text-decoration: line-through;
}
.origin-price.small {
  font-size: 12px;
}
.flash-tag {
  background: linear-gradient(135deg, #f97316, #ef4444);
  color: #fff;
  font-size: 11px;
  font-weight: 600;
  border-radius: 4px;
  padding: 2px 6px;
  line-height: 1.4;
}
.flash-saving {
  color: #ef4444;
  font-size: 12px;
}
.flash-count {
  margin-top: 6px;
  color: #f97316;
  font-size: 12px;
  display: flex;
  align-items: center;
  gap: 4px;
}
.flash-count.urgent {
  color: #ef4444;
  font-weight: 600;
}
.flash-count em {
  font-style: normal;
  color: var(--text-weak, #9aa0b4);
}
.sku-price-line {
  display: flex;
  align-items: baseline;
  gap: 6px;
}
.price-block {
  background: linear-gradient(90deg, #fff1f0, #fff);
  padding: 12px 16px;
  display: flex;
  flex-direction: column;
  align-items: flex-start;
  gap: 4px;
}
.sold {
  font-size: 12px;
}
.title-block {
  background: #fff;
  padding: 12px 16px;
}
.goods-title {
  font-size: 16px;
  font-weight: 700;
  line-height: 1.4;
}
.goods-sub {
  font-size: 13px;
  margin-top: 4px;
}
.sku-select {
  background: #fff;
  margin-top: 10px;
  padding: 14px 16px;
  display: flex;
  align-items: center;
  gap: 12px;
  font-size: 14px;
}
.sku-select .label {
  color: var(--muted);
}
.sku-select .value {
  flex: 1;
}
.desc {
  background: #fff;
  padding: 4px 16px 16px;
  font-size: 13px;
  line-height: 1.7;
  color: #5a6072;
}
.desc-imgs {
  margin-top: 10px;
  display: flex;
  flex-direction: column;
  gap: 10px;
}
.desc-imgs img {
  display: block;
  width: 100%;
  border-radius: 10px;
  background: #f0f1f7;
}
.desc-empty {
  height: 120px;
  display: flex;
  align-items: center;
  justify-content: center;
  font-size: 12px;
  color: var(--muted);
  background: #f7f8fc;
  border: 1px dashed var(--line);
  border-radius: 10px;
}
.action-bar {
  position: fixed;
  bottom: 0;
  left: 50%;
  transform: translateX(-50%);
  width: 100%;
  max-width: 430px;
  background: #fff;
  border-top: 1px solid var(--line);
  display: flex;
  align-items: center;
  gap: 8px;
  padding: 8px 12px;
  z-index: 10;
}
.action-icon {
  display: flex;
  flex-direction: column;
  align-items: center;
  font-size: 10px;
  color: var(--muted);
  min-width: 42px;
}
.action-icon.active {
  color: var(--price);
}
.btn-cart {
  flex: 1;
}
.btn-buy {
  flex: 1;
}
.sku-popup {
  padding: 16px;
}
.sku-popup-head {
  display: flex;
  justify-content: space-between;
  align-items: flex-start;
}
.sku-title {
  font-size: 13px;
  color: var(--muted);
  margin: 16px 0 8px;
}
.sku-options {
  display: flex;
  flex-wrap: wrap;
  gap: 8px;
}
.sku-option {
  padding: 8px 14px;
  border-radius: 16px;
  background: #f4f5fa;
  font-size: 13px;
  border: 1px solid transparent;
}
.sku-option.active {
  background: var(--brand-light);
  color: var(--brand);
  border-color: var(--brand);
  font-weight: 600;
}
.sku-quantity {
  display: flex;
  align-items: center;
  justify-content: space-between;
  padding: 18px 0;
  font-size: 14px;
}
.rating-card {
  display: flex;
  align-items: center;
  gap: 14px;
  background: #fff;
  margin-top: 10px;
  padding: 12px 16px;
}
.rating-score {
  display: flex;
  align-items: baseline;
  flex-shrink: 0;
}
.score-num {
  font-size: 24px;
  font-weight: 800;
  color: #ffb400;
  line-height: 1;
}
.score-unit {
  font-size: 12px;
  color: #ffb400;
  margin-left: 2px;
}
.rating-main {
  flex: 1;
}
.rating-meta {
  font-size: 11px;
  margin-top: 3px;
}
.consult-title {
  display: flex;
  align-items: center;
  justify-content: space-between;
}

.consult-ask {
  font-size: 12px;
  color: #4f46e5;
  cursor: pointer;
}

.consults {
  margin: 0 14px;
  background: #fff;
  border-radius: 12px;
  padding: 4px 0;
}

.consult {
  padding: 10px 12px;
  border-bottom: 1px solid #f0f1f6;
}

.consult:last-of-type {
  border-bottom: none;
}

.consult-meta {
  display: flex;
  align-items: center;
  justify-content: space-between;
  font-size: 12px;
  color: #9ca3af;
  margin-bottom: 3px;
}

.consult-q {
  font-size: 13px;
  line-height: 1.6;
  color: #1f2430;
  word-break: break-word;
}

.consult-a {
  margin-top: 6px;
  padding: 8px 10px;
  background: #f7f8fc;
  border-radius: 8px;
}

.consult-who {
  display: block;
  font-size: 12px;
  color: #4f46e5;
  margin-bottom: 2px;
}

.consult-reply {
  font-size: 13px;
  line-height: 1.6;
  color: #4a4f60;
  word-break: break-word;
}

.consults-empty {
  padding: 14px 12px;
  font-size: 12px;
  color: #9ca3af;
  text-align: center;
}

.consults-more {
  display: flex;
  align-items: center;
  justify-content: center;
  gap: 2px;
  padding: 10px 0;
  font-size: 12px;
  color: #4f46e5;
  cursor: pointer;
}

.ask-popup {
  padding: 16px 16px 22px;
}

.ask-popup-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  font-size: 15px;
  margin-bottom: 8px;
}

.ask-tip {
  font-size: 12px;
  line-height: 1.6;
  margin-bottom: 10px;
}

.ask-popup .van-field {
  background: #f7f8fc;
  border-radius: 8px;
  margin-bottom: 14px;
}

.comments-title {
  display: flex;
  align-items: center;
}
.comment-filters {
  display: flex;
  gap: 8px;
  padding: 0 16px 10px;
  overflow-x: auto;
}
.filter-chip {
  display: inline-flex;
  align-items: center;
  gap: 4px;
  flex-shrink: 0;
  font: inherit;
  font-size: 12px;
  color: var(--muted);
  background: #fff;
  border: 1px solid var(--line);
  border-radius: 999px;
  padding: 4px 12px;
  cursor: pointer;
}
.filter-chip.active {
  color: var(--brand);
  border-color: var(--brand);
  background: var(--brand-light);
  font-weight: 600;
}
.chip-count {
  font-size: 10px;
  opacity: 0.75;
}
.comments {
  background: #fff;
  padding: 2px 16px 14px;
}
.comment {
  padding: 12px 0;
  border-bottom: 1px solid var(--line);
}
.comment:last-child {
  border-bottom: none;
}
.comment-head {
  display: flex;
  align-items: center;
  gap: 8px;
}
.nick {
  font-size: 13px;
  font-weight: 600;
  color: #3a4053;
}
.comment-content {
  font-size: 13px;
  line-height: 1.6;
  color: #5a6072;
  margin-top: 6px;
  word-break: break-word;
}
.comment-imgs {
  display: flex;
  gap: 6px;
  margin-top: 8px;
}
.comment-imgs img {
  width: 72px;
  height: 72px;
  border-radius: 8px;
  object-fit: cover;
  background: #f0f1f7;
}
.comment-reply {
  margin-top: 8px;
  padding: 8px 10px;
  background: #f7f8fc;
  border-radius: 8px;
  font-size: 12px;
  color: #5a6072;
  line-height: 1.5;
}
.comment-time {
  font-size: 11px;
  margin-top: 6px;
}
.comments-empty {
  padding: 24px 0;
  text-align: center;
  font-size: 12px;
  color: var(--muted);
}
</style>
