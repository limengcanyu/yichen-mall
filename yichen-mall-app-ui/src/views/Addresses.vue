<script setup lang="ts">
import { onMounted, reactive, ref } from 'vue'
import { useRouter } from 'vue-router'
import { showConfirmDialog, showToast } from 'vant'
import { api, isMember } from '../api'

interface Address {
  id: number
  receiverName: string
  receiverPhone: string
  province: string
  city: string
  district: string
  detail: string
  isDefault: number
}

const router = useRouter()
const list = ref<Address[]>([])
const loading = ref(false)
const editing = ref(false)
const editingId = ref<number | null>(null)
const form = reactive({
  receiverName: '',
  receiverPhone: '',
  province: '',
  city: '',
  district: '',
  detail: '',
  isDefault: false,
})

async function load() {
  if (!isMember()) return
  loading.value = true
  try {
    list.value = (await api.get('/member/addresses')) as any
  } finally {
    loading.value = false
  }
}

function openCreate() {
  if (!isMember()) {
    router.push('/login')
    return
  }
  editingId.value = null
  Object.assign(form, {
    receiverName: '',
    receiverPhone: '',
    province: '',
    city: '',
    district: '',
    detail: '',
    isDefault: list.value.length === 0,
  })
  editing.value = true
}

function openEdit(a: Address) {
  editingId.value = a.id
  Object.assign(form, {
    receiverName: a.receiverName,
    receiverPhone: a.receiverPhone,
    province: a.province,
    city: a.city,
    district: a.district,
    detail: a.detail,
    isDefault: a.isDefault === 1,
  })
  editing.value = true
}

async function save() {
  if (!form.receiverName.trim()) return showToast('请填写收货人')
  if (!/^1[3-9]\d{9}$/.test(form.receiverPhone)) return showToast('请填写正确的手机号')
  if (!form.province.trim() || !form.city.trim() || !form.district.trim())
    return showToast('请填写省市区')
  if (!form.detail.trim()) return showToast('请填写详细地址')
  const payload = { ...form }
  if (editingId.value) {
    await api.put(`/member/addresses/${editingId.value}`, payload)
  } else {
    await api.post('/member/addresses', payload)
  }
  editing.value = false
  showToast('已保存')
  await load()
}

async function setDefault(a: Address) {
  if (a.isDefault === 1) return
  await api.put(`/member/addresses/${a.id}/default`)
  showToast('已设为默认')
  await load()
}

async function remove(a: Address) {
  await showConfirmDialog({
    title: '删除地址',
    message: `确定删除「${a.receiverName} ${a.detail}」吗？`,
  })
  await api.delete(`/member/addresses/${a.id}`)
  showToast('已删除')
  await load()
}

onMounted(load)
</script>

<template>
  <div class="page addresses">
    <van-nav-bar title="收货地址" left-arrow @click-left="router.back()" />

    <div v-if="!isMember()" class="empty">
      <van-empty description="登录后可保存常用收货地址" />
      <van-button type="primary" round class="login-btn" @click="router.push('/login')"
        >去登录</van-button
      >
    </div>

    <template v-else>
      <div v-for="a in list" :key="a.id" class="addr-card">
        <div class="addr-main" @click="openEdit(a)">
          <div class="addr-line">
            <span class="addr-name">{{ a.receiverName }}</span>
            <span class="addr-phone muted">{{ a.receiverPhone }}</span>
            <span v-if="a.isDefault === 1" class="tag">默认</span>
          </div>
          <div class="addr-detail">
            {{ a.province }} {{ a.city }} {{ a.district }} {{ a.detail }}
          </div>
        </div>
        <div class="addr-actions">
          <span class="action" @click="setDefault(a)">
            <van-icon :name="a.isDefault === 1 ? 'checked' : 'circle'" /> 默认
          </span>
          <span class="action" @click="openEdit(a)"><van-icon name="edit" /> 编辑</span>
          <span class="action danger" @click="remove(a)"><van-icon name="delete-o" /> 删除</span>
        </div>
      </div>

      <van-empty v-if="!loading && !list.length" description="还没有收货地址" />

      <div class="footer">
        <van-button type="primary" round block @click="openCreate">新增收货地址</van-button>
      </div>
    </template>

    <van-popup v-model:show="editing" position="bottom" round :style="{ paddingBottom: '12px' }">
      <div class="sheet">
        <div class="sheet-title">{{ editingId ? '编辑地址' : '新增地址' }}</div>
        <van-field v-model="form.receiverName" label="收货人" placeholder="姓名" maxlength="32" />
        <van-field
          v-model="form.receiverPhone"
          type="tel"
          label="手机号"
          placeholder="11 位手机号"
          maxlength="11"
        />
        <van-field v-model="form.province" label="省份" placeholder="如 浙江省" maxlength="32" />
        <van-field v-model="form.city" label="城市" placeholder="如 杭州市" maxlength="32" />
        <van-field v-model="form.district" label="区县" placeholder="如 西湖区" maxlength="32" />
        <van-field
          v-model="form.detail"
          label="详细地址"
          placeholder="街道、门牌号"
          maxlength="200"
        />
        <van-cell center title="设为默认地址">
          <template #right-icon>
            <van-switch v-model="form.isDefault" size="20" />
          </template>
        </van-cell>
        <div class="sheet-footer">
          <van-button round block type="primary" @click="save">保存</van-button>
        </div>
      </div>
    </van-popup>
  </div>
</template>

<style scoped>
.addresses {
  background: #f6f7fb;
  min-height: 100%;
  padding-bottom: 80px;
}
.addr-card {
  background: #fff;
  margin: 10px 12px;
  border-radius: 14px;
  padding: 14px 14px 8px;
}
.addr-line {
  display: flex;
  align-items: center;
  gap: 10px;
}
.addr-name {
  font-size: 15px;
  font-weight: 700;
}
.addr-phone {
  font-size: 12px;
}
.tag {
  font-size: 10px;
  color: var(--brand);
  border: 1px solid var(--brand);
  border-radius: 4px;
  padding: 0 4px;
}
.addr-detail {
  font-size: 13px;
  color: #4a4f63;
  margin-top: 8px;
  line-height: 1.5;
}
.addr-actions {
  display: flex;
  gap: 18px;
  justify-content: flex-end;
  border-top: 1px solid var(--line);
  margin-top: 12px;
  padding-top: 10px;
}
.action {
  font-size: 12px;
  color: #6b7280;
  display: flex;
  align-items: center;
  gap: 4px;
}
.action.danger {
  color: #ef4444;
}
.footer {
  position: absolute;
  left: 0;
  right: 0;
  bottom: 0;
  padding: 10px 14px 16px;
  background: #fff;
  border-top: 1px solid var(--line);
}
.empty {
  padding-top: 40px;
}
.login-btn {
  width: 160px;
  margin: 0 auto;
  display: block;
}
.sheet {
  padding-bottom: 8px;
}
.sheet-title {
  text-align: center;
  font-size: 15px;
  font-weight: 700;
  padding: 16px 0 8px;
}
.sheet-footer {
  padding: 12px 16px 4px;
}
</style>
