<script setup lang="ts">
import { computed } from 'vue'

const props = defineProps<{
  name: 'home' | 'rows' | 'chart' | 'budget' | 'bell' | 'refresh' | 'plus'
  | 'user' | 'search' | 'eye' | 'eye-off' | 'chevron' | 'check' | 'close' | 'file' | 'expense'
  | 'income' | 'transfer' | 'refund' | 'back' | 'calendar' | 'backspace'
  category?: string
}>()

const icon = computed(() => {
  if (props.name !== 'expense' || !props.category) return props.name
  if (/餐|饮食/.test(props.category)) return 'food'
  if (/交通|通勤|出行/.test(props.category)) return 'transport'
  if (/购物|采购/.test(props.category)) return 'shopping'
  return props.name
})
</script>

<template>
  <svg class="app-icon" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.65"
    stroke-linecap="round" stroke-linejoin="round" aria-hidden="true" focusable="false">
    <path v-if="name === 'home'" d="m3 10 9-7 9 7M5.5 9v11h13V9M10 20v-6h4v6" />
    <path v-else-if="name === 'rows'" d="M8 6h12M8 12h12M8 18h12M4 6h.01M4 12h.01M4 18h.01" />
    <path v-else-if="name === 'chart'" d="M4 20h16M6 15V9m6 6V5m6 10V8" />
    <path v-else-if="name === 'budget'" d="M20 9V6H5a2 2 0 0 0 0 4h15v9H5a2 2 0 0 1-2-2V8m17 5h-5v3h5" />
    <path v-else-if="name === 'bell'" d="M18 9a6 6 0 0 0-12 0c0 7-3 7-3 9h18c0-2-3-2-3-9m-8 12h4" />
    <path v-else-if="name === 'refresh'" d="M20 8a8 8 0 1 0 .3 7M20 3v5h-5" />
    <path v-else-if="name === 'user'" d="M16 7a4 4 0 1 1-8 0 4 4 0 0 1 8 0ZM4 21v-2a5 5 0 0 1 5-5h6a5 5 0 0 1 5 5v2Z" />
    <path v-else-if="name === 'search'" d="M16.5 10a6.5 6.5 0 1 1-13 0 6.5 6.5 0 0 1 13 0ZM15 15l5 5" />
    <path v-else-if="name === 'eye'" d="M2 12s3.5-6 10-6 10 6 10 6-3.5 6-10 6S2 12 2 12Zm13 0a3 3 0 1 1-6 0 3 3 0 0 1 6 0Z" />
    <path v-else-if="name === 'eye-off'" d="m4 4 16 16m-3-3.2A10.8 10.8 0 0 1 12 18c-6.5 0-10-6-10-6a14 14 0 0 1 3.5-3.7M9 6.5a11 11 0 0 1 3-.5c6.5 0 10 6 10 6a13 13 0 0 1-2 2.5M9.9 9.9a3 3 0 0 0 4.2 4.2" />
    <path v-else-if="name === 'chevron'" d="m10 6 6 6-6 6" />
    <path v-else-if="name === 'back'" d="m14 6-6 6 6 6" />
    <path v-else-if="name === 'check'" d="m5 12 4 4L19 6" />
    <path v-else-if="name === 'close'" d="m6 6 12 12M18 6 6 18" />
    <path v-else-if="name === 'file'" d="M5 3h9l5 5v13H5Zm9 0v6h5M8 13h8m-8 4h6" />
    <path v-else-if="icon === 'food'" d="M4 3v6a3 3 0 0 0 6 0V3M7 3v18m11-18c-2 2-3 5-3 9h4V3m0 9v9" />
    <path v-else-if="icon === 'transport'" d="M5 16V7c0-2.75 2-4 7-4s7 1.25 7 4v9a2 2 0 0 1-2 2H7a2 2 0 0 1-2-2Zm0-6h14M8 14h.01M16 14h.01m-8 4-2 3m10-3 2 3" />
    <path v-else-if="icon === 'shopping'" d="M5 8h14l2 13H3Zm4 2V6a3 3 0 0 1 6 0v4" />
    <path v-else-if="name === 'expense'" d="M5 9h14v11H5Zm-2-5h18v5H3Zm7 9h4" />
    <path v-else-if="name === 'income'" d="M5 17V7m5 10V9m5 8v-5m5 5V4M3 21h19" />
    <path v-else-if="name === 'transfer'" d="M3 8h17m-4-4 4 4-4 4m5 4H4m4-4-4 4 4 4" />
    <path v-else-if="name === 'refund'" d="m8 4-5 5 5 5M3 9h11a6 6 0 0 1 0 12h-3" />
    <path v-else-if="name === 'calendar'" d="M4 6h16v14H4Zm0 4h16M8 4v4m8-4v4" />
    <path v-else-if="name === 'backspace'" d="M9 5h12v14H9l-6-7Zm2 4 6 6m0-6-6 6" />
    <path v-else d="M12 5v14M5 12h14" />
  </svg>
</template>
