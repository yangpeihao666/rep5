<script setup lang="ts">
import { onMounted, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { demoLogin, fetchMe } from '../api/portal'

// 登录页：集团统一登录按钮 → 跳 BFF /api/auth/login → Keycloak 授权码+PKCE
const route = useRoute()
const router = useRouter()
const error = ref('')
const demoEnabled = ref(false)
const demoRole = ref('group-admin')

const DEMO_ROLES = [
  'group-admin', 'hq-purchasing', 'area-manager', 'store-manager',
  'procurement-specialist', 'warehouse', 'logistics',
  'production-manager', 'operator', 'quality',
  'hr-admin', 'employee', 'dispatcher', 'driver', 'warehouse-admin',
  'finance-accountant', 'finance-reviewer', 'cashier', 'executive-readonly',
]

onMounted(async () => {
  if (route.query.reason === 'token_expired') {
    error.value = '登录已过期，请重新登录'
  } else if (route.query.error) {
    error.value = '统一登录失败，请重试或联系管理员（' + String(route.query.error) + '）'
  }
  const me = await fetchMe()
  if (me.authenticated) {
    router.replace('/')
    return
  }
  demoEnabled.value = !!me.demoEnabled
})

function goUnifiedLogin() {
  // 顶层跳转 BFF，由 BFF 生成 state/nonce/PKCE 并 302 到 Keycloak
  window.location.href = import.meta.env.BASE_URL.replace(/\/$/, '') + '/api/auth/login'
}

async function goDemoLogin() {
  if (await demoLogin(demoRole.value)) {
    router.replace('/')
  } else {
    error.value = '演示模式未开启'
  }
}
</script>

<template>
  <main class="login">
    <section class="panel">
      <h1>餐饮集团统一门户</h1>
      <p class="sub">订货 · 供应链 ERP · 中央厨房 MES · 人事考勤 · 物流配送 TMS · 仓储作业 WMS · 财务，一次登录，单点通行</p>
      <p v-if="error" class="error">{{ error }}</p>
      <button class="primary" @click="goUnifiedLogin">集团统一登录</button>
      <!-- 本地演示模式：仅 BFF 关闭 OIDC 且开启 demo 时出现，生产不显示 -->
      <div v-if="demoEnabled" class="demo">
        <p>本地演示模式（无 Keycloak 联调）</p>
        <select v-model="demoRole">
          <option v-for="r in DEMO_ROLES" :key="r" :value="r">{{ r }}</option>
        </select>
        <button @click="goDemoLogin">以该角色进入</button>
      </div>
    </section>
  </main>
</template>

<style scoped>
.login { min-height: 100vh; display: grid; place-items: center; background: #f5f6f8; }
.panel { background: #fff; padding: 40px; border-radius: 12px; width: min(380px, 90vw); text-align: center; box-shadow: 0 8px 30px rgba(0,0,0,.08); }
.sub { color: #666; }
.primary { width: 100%; padding: 12px; font-size: 16px; color: #fff; background: #b03a2e; border: 0; border-radius: 8px; cursor: pointer; }
.error { color: #b03a2e; }
.demo { margin-top: 24px; border-top: 1px dashed #ddd; padding-top: 16px; color: #888; font-size: 14px; }
.demo select { margin-right: 8px; padding: 6px; }
</style>
