<script setup lang="ts">
import { RouterLink, RouterView } from 'vue-router'
import HealthBadge from './components/HealthBadge.vue'
import { useCurrentUser } from './composables/useCurrentUser'

const { userId, users, setUser } = useCurrentUser()

function onUserChange(event: Event) {
  setUser(Number((event.target as HTMLSelectElement).value))
}
</script>

<template>
  <div class="shell">
    <header class="header">
      <RouterLink to="/" class="wordmark" aria-label="VisitLog 홈">VisitLog<span aria-hidden="true">.</span></RouterLink>
      <nav class="nav" aria-label="주요 화면">
        <RouterLink to="/" class="nav-link" exact-active-class="is-active">기록장</RouterLink>
        <RouterLink to="/timeline" class="nav-link" active-class="is-active">타임라인</RouterLink>
        <RouterLink to="/journal" class="nav-link" active-class="is-active"
          :class="{ 'is-active': $route.name === 'day' }">일기</RouterLink>
        <RouterLink to="/map" class="nav-link" active-class="is-active">지도</RouterLink>
      </nav>
      <RouterLink to="/upload" class="button button-primary header-upload">사진 올리기</RouterLink>
      <label class="user-switch">
        <span class="sr-only">현재 사용자</span>
        <select :value="userId" @change="onUserChange">
          <option v-for="user in users" :key="user.id" :value="user.id">{{ user.label }}</option>
        </select>
      </label>
    </header>

    <main class="main">
      <!-- Changing the user or record ends the previous screen and its data requests. -->
      <RouterView :key="`${userId}:${$route.path}`" />
    </main>

    <footer class="footer">
      <HealthBadge />
      <span>사진과 방문 기록은 선택한 데모 사용자에게만 보여요.</span>
    </footer>
  </div>
</template>
