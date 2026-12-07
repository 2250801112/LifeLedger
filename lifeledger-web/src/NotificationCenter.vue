<script setup lang="ts">
import { computed, onMounted, onUnmounted, ref } from 'vue'
import { api, ApiError, describeError } from './api'
import type { Category, Ledger } from './api'
import { categoryLabel, displayTime, money } from './reports'
import type { BudgetNotification } from './reports'

const props = defineProps<{ ledgers: Ledger[]; amountsHidden: boolean }>()
const emit = defineEmits<{ expired: [] }>()
const messages = ref<BudgetNotification[]>()
const categoriesByLedger = ref(new Map<string, Category[]>())
const busy = ref(false)
const hasMore = ref(false)
const error = ref('')
const ledgerById = computed(() => new Map(props.ledgers.map(ledger => [ledger.id, ledger])))
const lifetime = new AbortController()
onUnmounted(() => lifetime.abort())

function failed(failure: unknown) {
  if (lifetime.signal.aborted) return
  if (failure instanceof ApiError && failure.status === 401) emit('expired')
  else error.value = describeError(failure)
}

async function load(beforeId?: string) {
  busy.value = true
  error.value = ''
  const query = beforeId ? `?beforeId=${encodeURIComponent(beforeId)}` : ''
  try {
    const next = await api<BudgetNotification[]>(`/notifications${query}`, { signal: lifetime.signal })
    if (lifetime.signal.aborted) return
    messages.value = beforeId ? [...messages.value!, ...next] : next
    hasMore.value = next.length === 50
    const pending = new Set(next.filter(message => message.categoryId !== null
      && ledgerById.value.has(message.ledgerId) && !categoriesByLedger.value.has(message.ledgerId))
      .map(message => message.ledgerId))
    await Promise.all([...pending].map(async id => {
      const categories = await api<Category[]>(`/ledgers/${id}/categories`, { signal: lifetime.signal })
      if (!lifetime.signal.aborted) categoriesByLedger.value.set(id, categories)
    }))
  } catch (failure) {
    failed(failure)
  } finally {
    busy.value = false
  }
}

onMounted(() => void load())

async function markRead(message: BudgetNotification) {
  busy.value = true
  error.value = ''
  try {
    await api(`/notifications/${message.id}`, { method: 'PATCH', signal: lifetime.signal })
    if (!lifetime.signal.aborted) message.readAt = new Date().toISOString()
  } catch (failure) {
    failed(failure)
  } finally {
    busy.value = false
  }
}
</script>

<template>
  <section class="finance-view" aria-labelledby="notification-heading">
    <header class="finance-heading">
      <h1 id="notification-heading">通知中心</h1>
      <button type="button" class="quiet" :disabled="busy" @click="load()">刷新通知</button>
    </header>
    <p v-if="error" class="error" role="alert">{{ error }}</p>
    <p v-if="busy" class="muted finance-status" role="status">正在处理通知…</p>
    <p v-if="messages && !messages.length" class="muted finance-status">暂无预算提醒。</p>
    <ul v-else-if="messages" class="finance-list notification-list">
      <li v-for="message in messages" :key="message.id" :class="{ unread: !message.readAt }">
        <div class="finance-line">
          <strong>预算已达 {{ message.threshold }}%</strong>
          <span class="muted">{{ message.readAt ? '已读' : '未读' }}</span>
        </div>
        <p>
          {{ ledgerById.get(message.ledgerId)?.name ?? `账本 ${message.ledgerId}` }} · {{ message.month }} ·
          {{ message.categoryId === null ? '总预算' : categoryLabel(message.categoryId, categoriesByLedger.get(message.ledgerId) ?? []) }}
        </p>
        <p v-if="!amountsHidden" class="finance-amount">已用 {{ money(message.spent) }} / {{ money(message.limit) }}</p>
        <div class="finance-line">
          <time class="muted" :datetime="message.createdAt">
            {{ displayTime(message.createdAt, ledgerById.get(message.ledgerId)?.timeZone ?? 'Asia/Shanghai') }}
          </time>
          <button v-if="!message.readAt" type="button" class="quiet" :disabled="busy"
            @click="markRead(message)">标记已读</button>
        </div>
      </li>
    </ul>
    <button v-if="hasMore" type="button" class="quiet older-notifications" :disabled="busy"
      @click="load(messages!.at(-1)!.id)">加载更早的通知</button>
  </section>
</template>
