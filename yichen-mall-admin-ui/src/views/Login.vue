<template>
  <div class="login-page">
    <!-- 品牌展示区 -->
    <section class="brand-side">
      <div class="brand-glow glow-a" />
      <div class="brand-glow glow-b" />
      <div class="brand-content">
        <div class="brand-logo">
          <span class="brand-mark">易</span>
          <span>易宸商城 <em>YiChen Mall</em></span>
        </div>

        <div class="brand-hero">
          <p class="eyebrow">简易之易 · 众星之宸</p>
          <h1>易用的<br />电商底座</h1>
          <p class="lede">
            从商品到订单，从支付到履约。<br />
            一套开箱即用的电商系统，让生意更简单。
          </p>
        </div>

        <div class="brand-features">
          <div class="feature">
            <span class="f-icon">⚡</span
            ><span><b>开箱即用</b><small>Docker 一键部署，五分钟跑通闭环</small></span>
          </div>
          <div class="feature">
            <span class="f-icon">🧩</span
            ><span><b>模块化架构</b><small>边界清晰，业务灵活可扩展</small></span>
          </div>
          <div class="feature">
            <span class="f-icon">🛡️</span
            ><span><b>稳定可靠</b><small>订单状态机与库存一致性保障</small></span>
          </div>
        </div>

        <p class="brand-foot">Apache-2.0 开源 · 为开发者与商家而造</p>
      </div>
    </section>

    <!-- 登录表单区 -->
    <section class="form-side">
      <div class="form-card yc-fade">
        <div class="form-head">
          <h2>欢迎回来</h2>
          <p>登录管理后台，继续打理你的生意</p>
        </div>

        <el-form :model="form" label-width="0" class="login-form" @keyup.enter="doLogin">
          <el-form-item>
            <el-input
              v-model="form.tenantCode"
              size="large"
              placeholder="店铺编码，留空进入平台自营（plat）"
              clearable
            >
              <template #prefix
                ><el-icon><Shop /></el-icon
              ></template>
            </el-input>
          </el-form-item>
          <el-form-item>
            <el-input v-model="form.username" size="large" placeholder="请输入用户名" clearable>
              <template #prefix
                ><el-icon><User /></el-icon
              ></template>
            </el-input>
          </el-form-item>
          <el-form-item>
            <el-input
              v-model="form.password"
              size="large"
              type="password"
              placeholder="请输入密码"
              show-password
              clearable
            >
              <template #prefix
                ><el-icon><Lock /></el-icon
              ></template>
            </el-input>
          </el-form-item>
          <el-button
            type="primary"
            size="large"
            class="submit-btn"
            :loading="loading"
            @click="doLogin"
          >
            登录控制台 <el-icon><ArrowRight /></el-icon>
          </el-button>
        </el-form>

        <div class="form-tip">
          <el-icon><InfoFilled /></el-icon>
          <span>
            本地开发默认账号 <code>admin</code> / <code>yichen123</code>，生产环境请修改；
            子店铺填其店铺编码登录，数据与平台自营完全隔离
          </span>
        </div>
      </div>
      <p class="form-footer">© 2026 易宸商城 YiChen Mall · 易用的电商底座</p>
    </section>
  </div>
</template>

<script setup lang="ts">
import { reactive, ref } from 'vue'
import { useRouter } from 'vue-router'
import { User, Lock, Shop, ArrowRight, InfoFilled } from '@element-plus/icons-vue'
import { api, fetchMyPermissions, saveLogin } from '../api'
import { clearPermState, savePermState } from '../utils/rbac'
import { loginTenantCode } from '../utils/tenant'

const router = useRouter()
/** tenantCode 留空等同于平台自营，避免老用户升级后必须多填一格 */
const form = reactive({ username: 'admin', password: '', tenantCode: '' })
const loading = ref(false)

async function doLogin() {
  if (!form.username || !form.password) return
  loading.value = true
  try {
    const payload: Record<string, string> = { username: form.username, password: form.password }
    const tenantCode = loginTenantCode(form.tenantCode)
    if (tenantCode) payload.tenantCode = tenantCode
    const data: any = await api.post('/auth/login', payload)
    saveLogin(data.accessToken, data.username || form.username, data.tenant)
    // 登录后第一件事是取权限：路由守卫只看缓存，缓存空会被判成零权限
    try {
      savePermState(await fetchMyPermissions())
    } catch {
      clearPermState()
    }
    router.push('/')
  } finally {
    loading.value = false
  }
}
</script>

<style scoped>
.login-page {
  display: flex;
  min-height: 100vh;
  background: #fff;
}

/* 左侧品牌区 */
.brand-side {
  position: relative;
  flex: 1.08;
  overflow: hidden;
  background: linear-gradient(145deg, #1e1b4b 0%, #312e81 45%, #4f46e5 100%);
  color: #fff;
}
.brand-glow {
  position: absolute;
  border-radius: 50%;
  filter: blur(2px);
  pointer-events: none;
}
.glow-a {
  width: 520px;
  height: 520px;
  top: -180px;
  right: -120px;
  background: radial-gradient(circle, rgba(129, 140, 248, 0.55), transparent 68%);
}
.glow-b {
  width: 420px;
  height: 420px;
  bottom: -160px;
  left: -100px;
  background: radial-gradient(circle, rgba(168, 85, 247, 0.35), transparent 70%);
}
.brand-content {
  position: relative;
  z-index: 1;
  height: 100%;
  max-width: 560px;
  margin: 0 auto;
  padding: 42px 56px;
  display: flex;
  flex-direction: column;
}
.brand-logo {
  display: flex;
  align-items: center;
  gap: 12px;
  font-size: 20px;
  font-weight: 700;
  letter-spacing: 0.5px;
}
.brand-logo em {
  font-size: 13px;
  font-style: normal;
  font-weight: 400;
  opacity: 0.65;
  letter-spacing: 1px;
}
.brand-mark {
  display: grid;
  place-items: center;
  width: 40px;
  height: 40px;
  border-radius: 12px;
  background: linear-gradient(135deg, #fbbf24, #f59e0b);
  color: #312e81;
  font-size: 21px;
  box-shadow: 0 8px 20px rgba(245, 158, 11, 0.3);
}
.brand-hero {
  margin-top: auto;
}
.eyebrow {
  margin: 0 0 14px;
  font-size: 13px;
  letter-spacing: 2px;
  color: #c7d2fe;
}
.brand-hero h1 {
  margin: 0;
  font-size: clamp(38px, 4.2vw, 56px);
  line-height: 1.18;
  font-weight: 800;
  letter-spacing: -1px;
}
.lede {
  margin: 22px 0 0;
  font-size: 15px;
  line-height: 1.9;
  color: #c7d2fe;
}
.brand-features {
  display: grid;
  gap: 16px;
  margin: 42px 0 36px;
}
.feature {
  display: flex;
  align-items: center;
  gap: 14px;
}
.f-icon {
  display: grid;
  place-items: center;
  width: 42px;
  height: 42px;
  border-radius: 11px;
  background: rgba(255, 255, 255, 0.1);
  border: 1px solid rgba(255, 255, 255, 0.16);
  font-size: 19px;
}
.feature span:last-child {
  display: flex;
  flex-direction: column;
  gap: 3px;
}
.feature b {
  font-size: 14px;
  font-weight: 600;
}
.feature small {
  font-size: 12px;
  color: #a5b4fc;
}
.brand-foot {
  margin: 0;
  font-size: 12px;
  color: #818cf8;
}

/* 右侧表单区 */
.form-side {
  flex: 0.92;
  display: flex;
  flex-direction: column;
  align-items: center;
  justify-content: center;
  padding: 40px;
}
.form-card {
  width: 100%;
  max-width: 400px;
}
.form-head h2 {
  margin: 0 0 8px;
  font-size: 28px;
  font-weight: 750;
  letter-spacing: -0.5px;
}
.form-head p {
  margin: 0 0 34px;
  color: var(--yc-muted);
  font-size: 14px;
}
.login-form :deep(.el-form-item) {
  margin-bottom: 20px;
}
.login-form :deep(.el-input__wrapper) {
  padding: 4px 12px;
}
.submit-btn {
  width: 100%;
  height: 46px;
  font-size: 15px;
  font-weight: 600;
  letter-spacing: 1px;
}
.submit-btn .el-icon {
  margin-left: 6px;
}
.form-tip {
  display: flex;
  align-items: flex-start;
  gap: 7px;
  margin-top: 24px;
  padding: 12px 14px;
  border-radius: 10px;
  background: #f5f6ff;
  color: #6b7280;
  font-size: 12px;
  line-height: 1.6;
}
.form-tip .el-icon {
  margin-top: 2px;
  color: #818cf8;
  flex-shrink: 0;
}
.form-tip code {
  color: #4f46e5;
  font-weight: 650;
}
.form-footer {
  margin: 36px 0 0;
  font-size: 12px;
  color: #9ca3af;
}

@media (max-width: 980px) {
  .brand-side {
    display: none;
  }
  .form-side {
    flex: 1;
  }
}
</style>
