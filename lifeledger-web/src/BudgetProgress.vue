<script setup lang="ts">
import { computed } from 'vue'
import type { Category } from './api'
import { amountInCents, categoryLabel, money, moneyFromCents } from './reports'
import type { Budget } from './reports'

const props = defineProps<{ budget: Budget; categories: Category[]; summary?: boolean; amountsHidden?: boolean }>()
const label = computed(() => props.budget.categoryId === null
  ? '总预算' : categoryLabel(props.budget.categoryId, props.categories))
const percent = computed(() => amountInCents(props.budget.spent) * 100n / amountInCents(props.budget.limit))
const barValue = computed(() => percent.value < 0n ? 0 : percent.value > 100n ? 100 : Number(percent.value))
const remaining = computed(() => amountInCents(props.budget.limit) - amountInCents(props.budget.spent))
</script>

<template>
  <div class="budget-track" :class="{ 'budget-warning-state': !amountsHidden && percent >= 80n, 'budget-reached-state': !amountsHidden && percent >= 100n }">
    <div class="budget-track-heading">
      <h3 v-if="summary">{{ label }}</h3>
      <strong v-else>{{ label }}</strong>
      <slot :label="label" />
    </div>
    <dl v-if="summary" class="budget-balance">
      <dt>{{ !amountsHidden && remaining < 0n ? '已超出' : '剩余额度' }}</dt>
      <dd>{{ amountsHidden ? '••••' : moneyFromCents(remaining < 0n ? -remaining : remaining) }}</dd>
    </dl>
    <progress v-if="!amountsHidden" :value="barValue" max="100" :aria-label="`${label}已使用 ${percent}%`" />
    <div class="budget-track-footer">
      <p class="muted">已用 {{ amountsHidden ? '••••' : money(budget.spent) }} / {{ amountsHidden ? '••••' : money(budget.limit) }}</p>
      <strong v-if="!amountsHidden">{{ percent }}%</strong>
    </div>
  </div>
</template>

<style scoped>
.budget-track { min-width: 0; --budget-fill: var(--olive); --budget-track: var(--line); }
.budget-track-heading, .budget-track-footer { display: flex; justify-content: space-between; align-items: center; gap: 8px; }
.budget-track-heading h3 { margin: 0; font-size: .95rem; }
.budget-track-heading :slotted(.quiet) { padding-inline: 8px; font-size: .84rem; }
.budget-balance { margin: 4px 0 13px; font-variant-numeric: tabular-nums; }
.budget-balance dt { color: var(--muted); font-size: .84rem; }
.budget-balance dd { margin: 2px 0 0; font-size: clamp(2rem, 8vw, 2.65rem); font-weight: 690; line-height: 1.15; overflow-wrap: anywhere; }
.budget-track progress {
  display: block;
  appearance: none;
  width: 100%;
  height: 6px;
  margin-block: 7px;
  overflow: hidden;
  border: 0;
  border-radius: 8px;
  background: var(--budget-track);
}
.budget-track progress::-webkit-progress-bar { background: var(--budget-track); }
.budget-track progress::-webkit-progress-value { border-radius: 8px; background: var(--budget-fill); }
.budget-track progress::-moz-progress-bar { border-radius: 8px; background: var(--budget-fill); }
.budget-track-footer { align-items: start; font-size: .84rem; font-variant-numeric: tabular-nums; }
.budget-track-footer p { min-width: 0; overflow-wrap: anywhere; }
.budget-track-footer strong { color: var(--budget-fill); }
.budget-warning-state { --budget-fill: #805416; }
.budget-reached-state { --budget-fill: #842b27; }
</style>
