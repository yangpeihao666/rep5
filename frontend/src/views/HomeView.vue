<script setup lang="ts">
import { onMounted, ref } from 'vue'
import { useRouter } from 'vue-router'
import { fetchCards, fetchMe, fetchTodos, logout } from '../api/portal'
import type { Me, SystemCard, SystemTodos } from '../api/portal'

// 首页：用户信息 + 三大系统入口卡片（按角色显隐，BFF 过滤）+ 跨系统待办汇总 + 统一退出
const router = useRouter()
const me = ref<Me | null>(null)
const cards = ref<SystemCard[]>([])
const todos = ref<SystemTodos[]>([])
const todoTotal = ref(0)
const loading = ref(true)

onMounted(async () => {
  const current = await fetchMe()
  if (!current.authenticated) {
    router.replace('/login')
    return
  }
  me.value = current
  cards.value = await fetchCards()
  // 待办聚合：单系统不可达时该卡片显示 unavailable，不阻塞整页
  const result = await fetchTodos()
  todos.value = result.systems
  todoTotal.value = result.total
  loading.value = false
})

function todosOf(system: string): SystemTodos | undefined {
  return todos.value.find((t) => t.system === system)
}

async function onLogout() {
  const url = await logout()
  window.location.href = url // 跳 Keycloak end-session 完成单点登出
}
</script>

<template>
  <main class="home">
    <header class="topbar">
      <div>
        <strong>餐饮集团统一门户</strong>
        <span v-if="me?.demo" class="badge">演示模式</span>
      </div>
      <div v-if="me" class="user">
        <span>{{ me.displayName }}（{{ me.username }}）</span>
        <span class="roles">{{ (me.roles ?? []).join('、') }}</span>
        <span v-if="me.storeCode">门店 {{ me.storeCode }}</span>
        <span v-if="me.regionCode">区域 {{ me.regionCode }}</span>
        <button @click="onLogout">退出登录</button>
      </div>
    </header>

    <section>
      <h2>系统入口</h2>
      <p v-if="!loading && cards.length === 0" class="empty">
        当前账号暂无可访问系统，请联系集团管理员开通角色。
      </p>
      <div class="cards">
        <article v-for="card in cards" :key="card.system" class="card">
          <h3>{{ card.displayName }}</h3>
          <p>{{ card.description }}</p>
          <!-- 待办角标：unavailable 时明确提示该系统暂不可达 -->
          <p v-if="todosOf(card.system)?.status === 'unavailable'" class="unavailable">
            待办暂不可达（系统维护或未启动）
          </p>
          <p v-else class="todo-count">待办 {{ todosOf(card.system)?.total ?? 0 }} 项</p>
          <a class="enter" :href="card.entryUrl">进入系统 →</a>
        </article>
      </div>
    </section>

    <section>
      <h2>待办汇总（共 {{ todoTotal }} 项）</h2>
      <div v-for="sys in todos" :key="sys.system" class="todo-block">
        <h3>{{ sys.displayName }}</h3>
        <p v-if="sys.status === 'unavailable'" class="unavailable">该系统暂不可达，待办稍后刷新。</p>
        <p v-else-if="sys.items.length === 0" class="empty">暂无待办</p>
        <ul v-else>
          <li v-for="item in sys.items" :key="item.title">
            <a :href="item.link">{{ item.title }}</a>
            <span class="count">{{ item.count }}</span>
          </li>
        </ul>
      </div>
    </section>
  </main>
</template>

<style scoped>
.home { max-width: 1080px; margin: 0 auto; padding: 24px; font-family: system-ui, sans-serif; }
.topbar { display: flex; justify-content: space-between; align-items: center; flex-wrap: wrap; gap: 12px; }
.badge { margin-left: 8px; color: #b03a2e; border: 1px solid #b03a2e; border-radius: 4px; padding: 0 6px; font-size: 12px; }
.user { display: flex; gap: 12px; align-items: center; color: #444; }
.roles { color: #888; font-size: 13px; }
.cards { display: grid; grid-template-columns: repeat(auto-fit, minmax(260px, 1fr)); gap: 16px; }
.card { border: 1px solid #e5e7eb; border-radius: 12px; padding: 20px; background: #fff; }
.enter { color: #b03a2e; font-weight: 600; text-decoration: none; }
.todo-count { color: #666; }
.unavailable { color: #d97706; }
.empty { color: #999; }
.todo-block ul { list-style: none; padding: 0; }
.todo-block li { display: flex; justify-content: space-between; padding: 8px 0; border-bottom: 1px solid #f0f0f0; }
.count { background: #b03a2e; color: #fff; border-radius: 999px; padding: 0 8px; }
</style>
