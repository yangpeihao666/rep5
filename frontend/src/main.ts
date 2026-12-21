import { createApp } from 'vue'
import { createRouter, createWebHistory } from 'vue-router'
import App from './App.vue'
import HomeView from './views/HomeView.vue'
import LoginView from './views/LoginView.vue'

// 路由只有登录/首页两页；登录态由 BFF Session 判定，前端守卫只做体验跳转（非权限控制）
const router = createRouter({
  history: createWebHistory(import.meta.env.BASE_URL),
  routes: [
    { path: '/', component: HomeView },
    { path: '/login', component: LoginView },
  ],
})

createApp(App).use(router).mount('#app')
