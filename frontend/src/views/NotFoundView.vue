<script setup lang="ts">
import { RouterLink } from 'vue-router'
import StateMessage from '../components/StateMessage.vue'
</script>

<template>
  <StateMessage kind="empty" title="없는 페이지예요" description="주소를 확인하거나 아래에서 다시 시작하세요.">
    <RouterLink to="/upload" class="button">기록 남기기</RouterLink>
  </StateMessage>
</template>
