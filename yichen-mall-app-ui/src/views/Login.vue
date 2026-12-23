<script setup lang="ts">
import { computed, ref } from 'vue'
import { useRouter } from 'vue-router'
import { showToast } from 'vant'
import { loginMember, registerMember } from '../api'
import { openPicker, shopLabelText, showShopTip } from '../stores/shop'

const router = useRouter()
const mode = ref<'login' | 'register'>('login')
const phone = ref('')
const password = ref('')
const nickname = ref('')
const submitting = ref(false)

const title = computed(() => (mode.value === 'login' ? '登录' : '注册'))
const canSubmit = computed(() => /^1[3-9]\d{9}$/.test(phone.value) && password.value.length >= 6)

function switchMode(next: 'login' | 'register') {
  mode.value = next
}

async function submit() {
  if (!canSubmit.value) {
    return showToast('请填写正确的手机号与至少 6 位密码')
  }
  submitting.value = true
  try {
    const result =
      mode.value === 'login'
        ? await loginMember(phone.value, password.value)
        : await registerMember(phone.value, password.value, nickname.value)

    const merged = result.mergedCartLines || 0
    if (merged > 0) {
      showToast(`已同步注册前的 ${merged} 件购物车商品`)
    } else {
      showToast(mode.value === 'login' ? '登录成功' : '注册成功')
    }
    // 购物车归属可能变化，回首页刷新数据
    setTimeout(() => router.replace('/mine'), 600)
  } catch {
    // 错误提示已由请求层统一处理
  } finally {
    submitting.value = false
  }
}
</script>

<template>
  <div class="page login">
    <van-nav-bar :title="title" left-arrow @click-left="router.back()" />

    <div class="brand">
      <div class="brand-logo">易宸</div>
      <div class="brand-name">易宸商城</div>
      <div class="brand-sub">登录后可跨设备同步购物车与订单</div>
      <div v-if="showShopTip" class="brand-shop" @click="openPicker">
        <van-icon name="shop-o" size="12" />
        <span>当前店铺「{{ shopLabelText }}」</span>
        <span class="brand-shop-switch">切换 ›</span>
      </div>
    </div>

    <div class="form-card">
      <div class="tabs">
        <div class="tab" :class="{ active: mode === 'login' }" @click="switchMode('login')">
          登录
        </div>
        <div class="tab" :class="{ active: mode === 'register' }" @click="switchMode('register')">
          注册
        </div>
      </div>

      <van-field
        v-model="phone"
        type="tel"
        label="手机号"
        placeholder="请输入 11 位手机号"
        maxlength="11"
      />
      <van-field
        v-model="password"
        type="password"
        label="密码"
        placeholder="6-32 位密码"
        maxlength="32"
      />
      <van-field
        v-if="mode === 'register'"
        v-model="nickname"
        label="昵称"
        placeholder="选填，默认「易宸会员」+ 手机尾号"
        maxlength="32"
      />

      <van-button
        type="primary"
        round
        block
        class="submit"
        :loading="submitting"
        :disabled="!canSubmit"
        @click="submit"
      >
        {{ mode === 'login' ? '登录' : '注册并登录' }}
      </van-button>

      <div class="hint muted">
        {{
          mode === 'login'
            ? '还没有账号？点上方「注册」，注册前加入购物车的商品会自动同步过来。'
            : '注册即同意《用户协议》与《隐私政策》，当前为本地演示环境。'
        }}
      </div>
    </div>

    <div class="guest-entry" @click="router.back()">
      <van-icon name="arrow-left" /> 先逛逛，稍后再登录
    </div>
  </div>
</template>

<style scoped>
.login {
  background: #f6f7fb;
  min-height: 100%;
}
.brand {
  text-align: center;
  padding: 28px 0 8px;
}
.brand-logo {
  width: 62px;
  height: 62px;
  margin: 0 auto 12px;
  border-radius: 18px;
  background: linear-gradient(135deg, #6366f1, #4338ca);
  color: #fff;
  font-size: 20px;
  font-weight: 800;
  display: grid;
  place-items: center;
  letter-spacing: 1px;
  box-shadow: 0 8px 20px rgba(79, 70, 229, 0.28);
}
.brand-name {
  font-size: 18px;
  font-weight: 700;
  color: #22263a;
}
.brand-sub {
  font-size: 12px;
  color: var(--muted);
  margin-top: 6px;
}
.brand-shop {
  display: inline-flex;
  align-items: center;
  gap: 4px;
  margin-top: 10px;
  padding: 5px 10px;
  border-radius: 999px;
  font-size: 12px;
  color: #4f46e5;
  background: #eef0ff;
  cursor: pointer;
}
.brand-shop-switch {
  font-weight: 600;
}
.form-card {
  background: #fff;
  margin: 14px 12px;
  border-radius: 16px;
  padding: 16px 4px 18px;
}
.tabs {
  display: flex;
  gap: 22px;
  padding: 0 16px 6px;
}
.tab {
  font-size: 16px;
  color: var(--muted);
  padding: 6px 0;
  position: relative;
  font-weight: 600;
}
.tab.active {
  color: #22263a;
}
.tab.active::after {
  content: '';
  position: absolute;
  left: 50%;
  bottom: 0;
  transform: translateX(-50%);
  width: 22px;
  height: 3px;
  border-radius: 2px;
  background: var(--brand);
}
.submit {
  margin: 18px 16px 0;
  width: calc(100% - 32px);
}
.hint {
  font-size: 11px;
  line-height: 1.6;
  padding: 12px 20px 0;
}
.guest-entry {
  text-align: center;
  font-size: 13px;
  color: var(--muted);
  padding: 8px 0 24px;
  display: flex;
  align-items: center;
  justify-content: center;
  gap: 4px;
}
</style>
