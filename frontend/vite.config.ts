import vue from '@vitejs/plugin-vue'
import { defineConfig, loadEnv } from 'vite'

export default defineConfig(({ mode }) => {
  const env = loadEnv(mode, process.cwd(), 'VISITLOG_')
  const target = env.VISITLOG_BACKEND_URL || 'http://localhost:8080'

  return {
    plugins: [vue()],
    // Only this browser key reaches the bundle; other VISITLOG_ values stay server-side.
    define: {
      __KAKAO_MAP_JS_KEY__: JSON.stringify(env.VISITLOG_KAKAO_MAP_JS_KEY || ''),
    },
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
