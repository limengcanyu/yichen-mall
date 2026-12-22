<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import { useRouter } from 'vue-router'
import { showToast } from 'vant'
import { doSignIn, isMember, signInBoard, signInRule, type SignInBoard, type SignInRuleView } from '../api'
import {
  monthGrid,
  monthSummaryText,
  nextBonusHint,
  progressCells,
  ruleTip,
  signButtonText,
  signToastText,
  streakText,
} from '../utils/signIn'

const router = useRouter()
const logged = ref(isMember())
const rule = ref<SignInRuleView | null>(null)
const board = ref<SignInBoard | null>(null)
const loading = ref(false)
const signing = ref(false)

const tip = computed(() => ruleTip(board.value?.rule || rule.value))
const buttonText = computed(() => (logged.value ? signButtonText(board.value) : '登录后签到'))
const streak = computed(() => streakText(board.value))
const cells = computed(() => progressCells(board.value))
const bonusHint = computed(() => nextBonusHint(board.value))
const grid = computed(() => monthGrid(board.value))
const monthText = computed(() => monthSummaryText(board.value))
const signed = computed(() => Boolean(board.value?.todaySigned))

onMounted(async () => {
  await Promise.all([loadRule(), loadBoard()])
})

async function loadRule() {
  try {
    rule.value = await signInRule()
  } catch {
    rule.value = null
  }
}

async function loadBoard() {
  if (!logged.value) return
  loading.value = true
  try {
    board.value = await signInBoard()
  } catch {
    board.value = null
  } finally {
    loading.value = false
  }
}

async function sign() {
  if (!logged.value) {
    router.push('/login')
    return
  }
  if (signed.value || signing.value) return
  signing.value = true
  try {
    const result = await doSignIn()
    showToast(signToastText(result.points, result.bonusPoints))
    await loadBoard()
  } catch (e: any) {
    showToast(e?.message || '签到失败，请稍后再试')
    await loadBoard()
  } finally {
    signing.value = false
  }
}
</script>

<template>
  <div class="page sign-in">
    <van-nav-bar title="每日签到" left-arrow @click-left="router.back()" />

    <div v-if="tip" class="rule-tip">
      <van-icon name="calendar-o" size="16" />
      <span>{{ tip }}</span>
    </div>

    <div class="sign-card">
      <div class="sign-head">
        <span class="sign-title">{{ logged ? streak : '签到来啦' }}</span>
        <span v-if="bonusHint" class="sign-bonus">{{ bonusHint }}</span>
      </div>

      <button class="sign-button" :class="{ done: signed }" :disabled="signing || loading" @click="sign">
        <span class="sign-main">{{ signing ? '签到中…' : buttonText }}</span>
        <span v-if="!logged" class="sign-sub">登录后每天都能领积分</span>
        <span v-else-if="signed" class="sign-sub">明天再来，别断签</span>
      </button>

      <div v-if="cells.length" class="streak">
        <div
          v-for="cell in cells"
          :key="cell.index"
          class="streak-cell"
          :class="{ on: cell.signed, today: cell.today, bonus: cell.bonus }"
        >
          <span class="streak-day">{{ cell.index }}</span>
          <span class="streak-mark">{{ cell.signed ? '✓' : cell.bonus ? '奖' : '' }}</span>
        </div>
      </div>
      <p v-if="cells.length" class="streak-hint">
        连签 {{ cells.length }} 天拿满一轮，第 {{ cells.length }} 天额外奖励
      </p>
    </div>

    <div v-if="logged" class="month-card">
      <div class="month-head">
        <span class="month-title">本月签到</span>
        <span class="month-sum">{{ monthText }}</span>
      </div>
      <div class="week-head">
        <span v-for="w in ['一', '二', '三', '四', '五', '六', '日']" :key="w">{{ w }}</span>
      </div>
      <div class="month-grid">
        <div
          v-for="cell in grid"
          :key="cell.key"
          class="month-cell"
          :class="{ blank: !cell.day, on: cell.signed, today: cell.today }"
        >
          <span v-if="cell.day">{{ cell.day }}</span>
        </div>
      </div>
      <p class="month-hint">只加积分余额，不计成长值；每人每天一次，重复签无效</p>
    </div>

    <p v-if="!logged" class="guest-hint">
      登录后每天可签一次，只加积分余额、不计成长值
    </p>
  </div>
</template>

<style scoped>
.page {
  min-height: 100vh;
  padding-bottom: 28px;
  background: #f5f6fa;
}
.rule-tip {
  display: flex;
  align-items: center;
  gap: 6px;
  margin: 10px 12px 0;
  padding: 9px 12px;
  border-radius: 12px;
  background: linear-gradient(135deg, #fff7e6, #fff1d6);
  color: #b45309;
  font-size: 12px;
  font-weight: 600;
}
.sign-card {
  margin: 10px 12px 0;
  padding: 16px;
  border-radius: 16px;
  background: #fff;
  box-shadow: 0 6px 18px rgba(17, 24, 39, 0.05);
}
.sign-head {
  display: flex;
  flex-wrap: wrap;
  align-items: baseline;
  justify-content: space-between;
  gap: 4px 8px;
}
.sign-title {
  font-size: 14px;
  font-weight: 600;
  color: #111827;
}
.sign-bonus {
  font-size: 12px;
  color: #b45309;
  white-space: nowrap;
}
.sign-button {
  display: flex;
  flex-direction: column;
  align-items: center;
  justify-content: center;
  gap: 4px;
  width: 100%;
  height: 96px;
  margin-top: 14px;
  border: none;
  border-radius: 16px;
  background: linear-gradient(135deg, #4f46e5, #7c3aed);
  color: #fff;
  box-shadow: 0 10px 22px rgba(79, 70, 229, 0.28);
}
.sign-button.done {
  background: linear-gradient(135deg, #f3f4f6, #e5e7eb);
  color: #6b7280;
  box-shadow: none;
}
.sign-main {
  font-size: 18px;
  font-weight: 700;
  letter-spacing: 0.5px;
}
.sign-sub {
  font-size: 12px;
  opacity: 0.85;
}
.streak {
  display: flex;
  gap: 6px;
  margin-top: 16px;
  overflow-x: auto;
  padding-bottom: 2px;
}
.streak-cell {
  position: relative;
  flex: 1 0 34px;
  min-width: 34px;
  height: 46px;
  border-radius: 10px;
  background: #f3f4f6;
  color: #9ca3af;
  display: flex;
  flex-direction: column;
  align-items: center;
  justify-content: center;
  font-size: 11px;
}
.streak-cell.on {
  background: linear-gradient(135deg, #eef2ff, #e0e7ff);
  color: #4338ca;
  font-weight: 600;
}
.streak-cell.today {
  outline: 2px solid #6366f1;
  outline-offset: 1px;
}
.streak-cell.bonus::after {
  content: '';
  position: absolute;
  top: 3px;
  right: 3px;
  width: 5px;
  height: 5px;
  border-radius: 50%;
  background: #f59e0b;
}
.streak-day {
  font-size: 12px;
}
.streak-mark {
  font-size: 11px;
  line-height: 1.2;
}
.streak-hint {
  margin: 8px 0 0;
  font-size: 11px;
  color: #9ca3af;
  text-align: center;
}
.month-card {
  margin: 10px 12px 0;
  padding: 16px;
  border-radius: 16px;
  background: #fff;
  box-shadow: 0 6px 18px rgba(17, 24, 39, 0.05);
}
.month-head {
  display: flex;
  align-items: baseline;
  justify-content: space-between;
}
.month-title {
  font-size: 14px;
  font-weight: 600;
  color: #111827;
}
.month-sum {
  font-size: 12px;
  color: #6b7280;
}
.week-head {
  display: grid;
  grid-template-columns: repeat(7, 1fr);
  margin-top: 12px;
  font-size: 11px;
  color: #9ca3af;
  text-align: center;
}
.month-grid {
  display: grid;
  grid-template-columns: repeat(7, 1fr);
  gap: 4px;
  margin-top: 6px;
}
.month-cell {
  height: 34px;
  border-radius: 8px;
  display: flex;
  align-items: center;
  justify-content: center;
  font-size: 12px;
  color: #4b5563;
  background: #f9fafb;
}
.month-cell.blank {
  background: transparent;
}
.month-cell.on {
  background: linear-gradient(135deg, #6366f1, #818cf8);
  color: #fff;
  font-weight: 600;
}
.month-cell.today {
  box-shadow: inset 0 0 0 2px #312e81;
}
.month-hint {
  margin: 10px 0 0;
  font-size: 11px;
  color: #9ca3af;
  text-align: center;
}
.guest-hint {
  margin: 16px 24px 0;
  font-size: 12px;
  line-height: 1.7;
  color: #9ca3af;
  text-align: center;
}
</style>
