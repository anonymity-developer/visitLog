import vue from '@vitejs/plugin-vue'
import { defineConfig, loadEnv } from 'vite'

export default defineConfig(({ mode }) => {
  const env = loadEnv(mode, process.cwd(), 'VISITLOG_')
  const target = env.VISITLOG_BACKEND_URL || 'http://localhost:8080'

  return {
    plugins: [vue()],
    server: {
      host: env.VISITLOG_FRONTEND_HOST || '127.0.0.1',
      port: 5173,
      strictPort: true,
      proxy: {
        '/actuator/health': { target, changeOrigin: true },
        '/api': { target, changeOrigin: true },
      },
    },
  }
})
