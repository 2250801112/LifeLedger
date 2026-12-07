<script setup lang="ts">
import { computed } from 'vue'
import AppIcon from './AppIcon.vue'
import type { LedgerRecord } from './api'
import { money } from './reports'

const props = defineProps<{
  record: LedgerRecord
  accountNames: ReadonlyMap<string, string>
  categoryNames: ReadonlyMap<string, string>
  timeLabel: string
  busy: boolean
  amountsHidden?: boolean
  highlighted?: boolean
}>()
const emit = defineEmits<{ edit: [record: LedgerRecord] }>()
const recordIcons = { EXPENSE: 'expense', INCOME: 'income', TRANSFER: 'transfer', REFUND: 'refund' } as const

const detail = computed(() => {
  const record = props.record
  const account = props.accountNames.get(record.accountId)
  if (record.type === 'TRANSFER') {
    return { name: '转账', context: `${account} → ${props.accountNames.get(record.toAccountId)}`, sign: '' }
  }
  const category = props.categoryNames.get(record.categoryId)
  if (record.type === 'REFUND') return { name: '退款', context: `${category} · ${account}`, sign: '+' }
  return {
    name: category,
    context: record.note ? `${category} · ${account}` : account,
    sign: record.type === 'INCOME' ? '+' : '−',
  }
})
</script>

<template>
  <button class="record-row" :class="{ 'just-saved': highlighted }" type="button" :disabled="busy" @click="emit('edit', record)">
    <span class="record-icon">
      <AppIcon :name="recordIcons[record.type]" :category="categoryNames.get(record.categoryId ?? '')" />
    </span>
    <span class="row-details">
      <strong>{{ record.note || detail.name }}</strong>
      <small><template v-if="record.type === 'REFUND' && record.note">退款 · </template>{{ detail.context }} · <time :datetime="record.occurredAt">{{ timeLabel }}</time></small>
    </span>
    <span class="row-money" :class="{ income: detail.sign === '+' }">{{ amountsHidden ? '••••' : detail.sign + money(record.amount) }}</span>
    <span class="sr-only">编辑这笔流水</span>
  </button>
</template>
