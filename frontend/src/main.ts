import 'pretendard/dist/web/variable/pretendardvariable-dynamic-subset.css'
import 'v-calendar/style.css'
import { createApp } from 'vue'
import App from './App.vue'
import { router } from './router'
import './style.css'
import './styles/design.css'

createApp(App).use(router).mount('#app')
