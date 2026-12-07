<script setup lang="ts">
import { computed, nextTick, onUnmounted, ref, watch } from 'vue'
import { api, ApiError, describeError } from './api'
import type { Category, Ledger } from './api'
import AppIcon from './AppIcon.vue'
import BudgetProgress from './BudgetProgress.vue'
import { amountInCents } from './reports'
import type { Budget } from './reports'

const props = defineProps<{ ledger: Ledger; categories: Category[]; amountsHidden?: boolean }>()
const emit = defineEmits<{ expired: []; saved: [] }>()
const month = defineModel<string>('month', { required: true })
const budgets = ref<Budget[]>()
const loading = ref(false)
const saving = ref(false)
const loadError = ref('')
const saveError = ref('')
const status = ref('')
const reload = ref(0)
const editor = ref<HTMLFormElement>()
const limitField = ref<HTMLInputElement>()
type BudgetDraft = Pick<Budget, 'categoryId' | 'limit'> & { id?: string }
const draft = ref<BudgetDraft>()
const lifetime = new AbortController()
onUnmounted(() => lifetime.abort())

const totalBudget = computed(() => budgets.value?.find(budget => budget.categoryId === null))
const categoryBudgets = computed(() => budgets.value?.filter(budget => budget.categoryId !== null) ?? [])
const unusedCategories = computed(() => {
  const used = new Set(budgets.value?.map(budget => budget.categoryId))
  return props.categories.filter(category => category.type === 'EXPENSE' && !used.has(category.id))
})

function resetTotalDraft() {
  const total = totalBudget.value
  draft.value = { id: total?.id, categoryId: null, limit: props.amountsHidden ? '' : total?.limit ?? '' }
  saveError.value = ''
}

watch(() => props.amountsHidden, () => {
  if (draft.value && !saving.value) resetTotalDraft()
})

watch([month, reload], async ([value], previous, cleanup) => {
  const pending = new AbortController()
  cleanup(() => pending.abort())
  if (value !== previous[0]) {
    budgets.value = undefined
    draft.value = undefined
    status.value = ''
  }
  if (!value) {
    loading.value = false
    loadError.value = ''
    return
  }
  loadError.value = ''
  loading.value = true
  try {
    const result = await api<Budget[]>(`/ledgers/${props.ledger.id}/budgets?month=${encodeURIComponent(value)}`,
      { signal: pending.signal })
    if (!pending.signal.aborted) {
      budgets.value = result
      if (!draft.value) resetTotalDraft()
    }
  } catch (failure) {
    if (pending.signal.aborted) return
    if (failure instanceof ApiError && failure.status === 401) emit('expired')
    else loadError.value = describeError(failure)
  } finally {
    if (!pending.signal.aborted) loading.value = false
  }
}, { immediate: true })

function addCategoryBudget() {
  return edit({ categoryId: unusedCategories.value[0].id, limit: '' })
}

async function edit(budget: BudgetDraft) {
  draft.value = { ...budget, limit: props.amountsHidden ? '' : budget.limit }
  saveError.value = ''
  status.value = ''
  await nextTick()
  limitField.value?.focus({ preventScroll: true })
  editor.value?.scrollIntoView({ block: 'nearest' })
}

async function save() {
  const change = draft.value!
  const limit = change.limit
  if (!/^[0-9]{1,16}(\.[0-9]{1,2})?$/.test(limit) || amountInCents(limit) === 0n) {
    saveError.value = '请输入大于零的金额，最多保留两位小数。'
    return
  }
  saving.value = true
  saveError.value = ''
  const path = `/ledgers/${props.ledger.id}/budgets`
  try {
    const result = await api<Budget>(change.id ? `${path}/${change.id}` : path, {
      method: change.id ? 'PUT' : 'POST',
      body: { month: month.value, categoryId: change.categoryId, limit },
      signal: lifetime.signal,
    })
    if (lifetime.signal.aborted) return
    const others = budgets.value!.filter(budget => budget.id !== result.id)
    budgets.value = result.categoryId === null ? [result, ...others] : [...others, result]
    resetTotalDraft()
    status.value = '预算已保存。'
    emit('saved')
  } catch (failure) {
    if (lifetime.signal.aborted) return
    if (failure instanceof ApiError && failure.status === 401) emit('expired')
    else saveError.value = describeError(failure)
  } finally {
    saving.value = false
  }
}
</script>

<template>
  <div class="budget-content">
    <div class="budget-period">
      <label><span class="sr-only">预算月份</span><input v-model="month" type="month" required min="1000-01" max="9999-12" :disabled="saving" /></label>
      <button type="button" class="icon-button" aria-label="刷新预算" title="刷新预算"
        :disabled="loading || saving || !month" @click="reload++"><AppIcon name="refresh" /></button>
    </div>
    <div v-if="loadError" class="error finance-line">
      <p role="alert">{{ loadError }}</p>
      <button type="button" class="quiet" :disabled="saving" @click="reload++">重试</button>
    </div>
    <p v-if="loading" class="finance-load-state muted" role="status">
      <span class="loading-indicator" aria-hidden="true"></span>{{ budgets ? '正在刷新预算…' : '正在加载预算…' }}
    </p>
    <template v-if="budgets && draft">
      <BudgetProgress v-if="totalBudget" :budget="totalBudget" :categories="categories" :amounts-hidden="amountsHidden" summary>
        <button v-if="draft.categoryId !== null" type="button" class="quiet" :disabled="loading || saving" aria-label="编辑总预算"
          @click="edit(totalBudget)">编辑</button>
      </BudgetProgress>
      <div v-else class="budget-unset">
        <h3>总预算</h3>
        <p class="muted">尚未设置</p>
        <button v-if="draft.categoryId !== null" type="button" class="quiet" :disabled="loading || saving"
          @click="resetTotalDraft">设置总预算</button>
      </div>
      <form ref="editor" class="budget-limit-form" @submit.prevent="save">
        <h3 v-if="draft.categoryId !== null">{{ draft.id ? '编辑分类预算' : '添加分类预算' }}</h3>
        <label v-if="draft.categoryId !== null && !draft.id">预算分类
          <select v-model="draft.categoryId" :disabled="saving">
            <option v-for="scope in unusedCategories" :key="scope.id" :value="scope.id">{{ scope.name }}</option>
          </select>
        </label>
        <label>预算金额（元）
          <input ref="limitField" v-model.trim="draft.limit" inputmode="decimal" required maxlength="19" :disabled="saving" />
        </label>
        <p v-if="saveError" class="error" role="alert">{{ saveError }}</p>
        <button type="submit" class="primary" :disabled="loading || saving">{{ saving ? '正在保存…' : '保存预算' }}</button>
        <button v-if="draft.categoryId !== null" type="button" class="quiet" :disabled="saving"
          @click="resetTotalDraft">取消</button>
      </form>
      <p v-if="status" class="budget-saved" role="status"><AppIcon name="check" />{{ status }}</p>
      <section v-if="categoryBudgets.length || unusedCategories.length" class="budget-categories" aria-labelledby="category-budgets-heading">
        <header>
          <h3 id="category-budgets-heading">分类预算</h3>
          <button v-if="unusedCategories.length" type="button" class="quiet icon-action" :disabled="loading || saving"
            @click="addCategoryBudget"><AppIcon name="plus" />添加分类预算</button>
        </header>
        <ul v-if="categoryBudgets.length" class="budget-category-list">
          <li v-for="budget in categoryBudgets" :key="budget.id">
            <BudgetProgress v-slot="{ label }" :budget="budget" :categories="categories" :amounts-hidden="amountsHidden">
              <button type="button" class="quiet" :disabled="loading || saving" :aria-label="`编辑${label}预算`"
                @click="edit(budget)">编辑</button>
            </BudgetProgress>
          </li>
        </ul>
      </section>
    </template>
  </div>
</template>

<style scoped>
.budget-content { display: grid; gap: 14px; }
.budget-content h3 { margin: 0; font-size: .95rem; }
.budget-period, .budget-categories header {
  display: flex;
  justify-content: space-between;
  align-items: center;
  gap: 8px;
}
.budget-period { border-bottom: 1px solid var(--line); padding-bottom: 8px; }
.budget-period input { width: auto; border: 0; padding-inline: 0; color: var(--ink); }
.budget-unset { display: flex; align-items: center; gap: 8px; }
.budget-limit-form { display: grid; gap: 9px; scroll-margin-block: 12px; }
.budget-limit-form :is(input, select) { border-color: var(--line); background: var(--surface); }
.budget-limit-form input { min-height: 50px; font-size: 1.25rem; font-variant-numeric: tabular-nums; }
.budget-limit-form .primary { min-height: 49px; }
.budget-categories { border-top: 1px solid var(--line); padding-top: 8px; }
.budget-categories .icon-action { padding-inline: 8px; font-size: .84rem; }
.budget-categories .app-icon { width: 16px; height: 16px; }
.budget-category-list { list-style: none; padding: 0; }
.budget-category-list li { border-top: 1px solid var(--line); padding-block: 6px 11px; }
.budget-saved { display: flex; align-items: center; gap: 7px; color: var(--olive); font-weight: 650; }
.budget-saved .app-icon { width: 20px; height: 20px; padding: 3px; border-radius: 50%; background: var(--lime); }
</style>
