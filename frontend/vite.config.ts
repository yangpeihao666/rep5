import { defineConfig } from 'vitest/config'
import vue from '@vitejs/plugin-vue'

// 门户前端：Vue3 + Vite + TS（与订货系统同栈，团队零学习成本；不引 Element Plus，门户页面轻量）
// 开发期端口 5175（避开订货 5173 / ERP 5174），/api 代理到门户 BFF 8083；生产构建产物可由 nginx /portal/ 静态托管或 BFF 同源托管。
// 经 nginx 子路径部署时构建需设 base：VITE_BASE=/portal/ npm run build
export default defineConfig({
  plugins: [vue()],
  base: process.env.VITE_BASE || '/',
  server: {
    port: 5175,
    proxy: {
      '/api': { target: 'http://localhost:8083', changeOrigin: true },
    },
  },
  test: {
    environment: 'jsdom',
  },
})
