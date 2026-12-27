<script setup lang="ts">
import { onMounted, ref } from 'vue'
import { useRouter } from 'vue-router'
import { fetchCards, fetchEventHealth, fetchMe, fetchTodos, loginEntryUrl, logout, todoStatusLabel } from '../api/portal'
import type { EventHealth, Me, SystemCard, SystemTodos } from '../api/portal'

// 首页：用户信息 + 各系统入口卡片（按角色显隐，BFF 过滤）+ 跨系统待办汇总 + 统一退出
const router = useRouter()
const me = ref<Me | null>(null)
const cards = ref<SystemCard[]>([])
const todos = ref<SystemTodos[]>([])
const todoTotal = ref(0)
const loading = ref(true)
// 明确 re-login 信号：令牌过期且刷新被拒时提示重新登录，不静默失效
const reLoginRequired = ref(false)
const reLoginUrl = ref('')
const eventHealth = ref<EventHealth | null>(null)

onMounted(async () => {
  const current = await fetchMe()
  if (!current.authenticated) {
    // 区分未登录与令牌过期：后者登录页给出过期提示
    router.replace(current.authState === 'token_expired' ? '/login?reason=token_expired' : '/login')
    return
  }
  me.value = current
  cards.value = await fetchCards()
  // 待办聚合：单系统不可达时该卡片显示 unavailable，不阻塞整页
  const result = await fetchTodos()
  todos.value = result.systems
  todoTotal.value = result.total
  reLoginRequired.value = result.reLoginRequired
  reLoginUrl.value = loginEntryUrl(result.loginUrl)
  // 事件核对预留位：数据源未接入时展示说明，不阻塞首页
  eventHealth.value = await fetchEventHealth().catch(() => null)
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

    <!-- 令牌过期明确提示：已加载的卡片/待办保留，点此重新走统一登录 -->
    <p v-if="reLoginRequired" class="relogin-banner">
      登录已过期，部分系统待办无法刷新。
      <a :href="reLoginUrl">重新登录</a>
    </p>

    <section>
      <h2>系统入口</h2>
      <p v-if="!loading && cards.length === 0" class="empty">
        当前账号暂无可访问系统，请联系集团管理员开通角色。
      </p>
      <div class="cards">
        <article v-for="card in cards" :key="card.system" class="card">
          <h3>{{ card.displayName }}</h3>
          <p>{{ card.description }}</p>
          <!-- 待办角标：区分令牌过期/无权限/系统不可用 -->
          <p :class="todosOf(card.system)?.status === 'ok' ? 'todo-count' : 'unavailable'">
            {{ todoStatusLabel(todosOf(card.system)) }}
          </p>
          <a class="enter" :href="card.entryUrl">进入系统 →</a>
        </article>
      </div>
    </section>

    <section>
      <h2>待办汇总（共 {{ todoTotal }} 项）</h2>
      <div v-for="sys in todos" :key="sys.system" class="todo-block">
        <h3>{{ sys.displayName }}</h3>
        <p v-if="sys.status !== 'ok'" class="unavailable">{{ todoStatusLabel(sys) }}</p>
        <p v-else-if="sys.items.length === 0" class="empty">暂无待办</p>
        <ul v-else>
          <li v-for="item in sys.items" :key="item.title">
            <a :href="item.link">{{ item.title }}</a>
            <span class="count">{{ item.count }}</span>
          </li>
        </ul>
      </div>
    </section>

    <!-- 跨系统事件核对报表预留位：口径见 docs/事件契约总表.md，数据源接入后在此按日展示生产/消费计数对比 -->
    <section>
      <h2>跨系统事件核对{{ eventHealth?.date ? `（${eventHealth.date}）` : '' }}</h2>
      <p v-if="!eventHealth || eventHealth.status === 'not_connected'" class="empty">
        {{ eventHealth?.message ?? '事件核对数据源未接入，接入后在此展示各 topic 按日生产/消费计数与差异告警。' }}
      </p>
      <table v-else class="event-table">
        <thead>
          <tr><th>Topic</th><th>事件</th><th>生产者</th><th>生产数</th><th>消费（成功/跳过/失败/死信）</th><th>差异</th></tr>
        </thead>
        <tbody>
          <tr v-for="row in eventHealth.rows" :key="row.topic + row.eventType">
            <td>{{ row.topic }}</td>
            <td>{{ row.eventType }}</td>
            <td>{{ row.producer }}</td>
            <td>{{ row.produced }}</td>
            <td>
              <span v-for="c in row.consumers" :key="c.system">
                {{ c.system }}：{{ c.consumed }}/{{ c.skipped }}/{{ c.failed }}/{{ c.deadLetter }}；
              </span>
            </td>
            <td :class="row.diff !== 0 ? 'unavailable' : ''">{{ row.diff }}</td>
          </tr>
        </tbody>
      </table>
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
.relogin-banner { background: #fef3c7; border: 1px solid #d97706; border-radius: 8px; padding: 12px 16px; color: #92400e; }
.relogin-banner a { color: #b03a2e; font-weight: 600; }
.event-table { width: 100%; border-collapse: collapse; font-size: 14px; }
.event-table th, .event-table td { border-bottom: 1px solid #e5e7eb; padding: 8px; text-align: left; }
</style>
