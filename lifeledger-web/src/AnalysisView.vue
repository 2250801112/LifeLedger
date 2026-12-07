<script setup lang="ts">
import { computed, ref, watch } from 'vue'
import { api, ApiError, describeError } from './api'
import type { Category, Ledger, LedgerRecord } from './api'
import AppIcon from './AppIcon.vue'
import RecordRow from './RecordRow.vue'
import { amountInCents, categoryLabel, displayTime, money, moneyFromCents } from './reports'
import type { Overview, Statistics } from './reports'

const props = defineProps<{
  ledger: Ledger
  categories: Category[]
  records: LedgerRecord[]
  mode: 'overview' | 'statistics'
  canRecord: boolean
  busy: boolean
  accountNames: ReadonlyMap<string, string>
  categoryNames: ReadonlyMap<string, string>
  amountsHidden: boolean
  savedRecordId?: string
  recordRevision: number
}>()
const month = defineModel<string>('month', { required: true })
const emit = defineEmits<{
  expired: []
  records: []
  budgets: []
  record: [record: LedgerRecord]
  setup: []
  privacy: []
  notifications: []
}>()

const isHome = computed(() => props.mode === 'overview')
const overview = ref<Overview>()
const statistics = ref<Statistics>()
const summary = computed(() => overview.value ?? statistics.value)
const refreshing = ref(false)
const loadError = ref('')
const reload = ref(0)
const selectedWeek = ref(0)
const weekRanges = ['1–7日', '8–14日', '15–21日', '22日至月底']

const recordDate = computed(() => new Intl.DateTimeFormat('sv-SE', {
  timeZone: props.ledger.timeZone, year: 'numeric', month: '2-digit', day: '2-digit',
}))
const recordTime = computed(() => new Intl.DateTimeFormat('zh-CN', {
  timeZone: props.ledger.timeZone, month: 'long', day: 'numeric', hour: '2-digit', minute: '2-digit', hourCycle: 'h23',
}))
const recordDates = computed(() => new Map(props.records.map(record => [
  record.id, recordDate.value.format(new Date(record.occurredAt)),
])))
const recentRecords = computed(() => props.records
  .filter(record => recordDates.value.get(record.id)!.startsWith(month.value + '-'))
  .slice(0, 3))

const totalBudget = computed(() => {
  const budget = overview.value?.budgets.find(item => item.categoryId === null)
  if (!budget) return undefined
  const limit = amountInCents(budget.limit)
  const spent = amountInCents(budget.spent)
  const remaining = limit - spent
  const percent = spent * 100n / limit
  return {
    limit: budget.limit,
    spent: budget.spent,
    status: remaining < 0n ? '已超出' : '剩余',
    difference: moneyFromCents(remaining < 0n ? -remaining : remaining),
    percent,
    progress: Math.min(100, Math.max(0, Number(percent))),
  }
})

const weeklyExpense = computed(() => {
  const totals = [0n, 0n, 0n, 0n]
  for (const record of props.records) {
    if (record.type !== 'EXPENSE' && record.type !== 'REFUND') continue
    // A refund reduces its original expense in both the original month and the original week's bar.
    const id = record.type === 'REFUND' ? record.originalRecordId : record.id
    const date = recordDates.value.get(id)!
    if (!date.startsWith(month.value + '-')) continue
    const week = Math.min(Math.floor((Number(date.slice(-2)) - 1) / 7), 3)
    const amount = amountInCents(record.amount)
    totals[week] += record.type === 'REFUND' ? -amount : amount
  }
  return totals
})
const weeks = computed(() => {
  const maximum = weeklyExpense.value.reduce((highest, amount) => amount > highest ? amount : highest, 1n)
  return weeklyExpense.value.map((amount, index) => ({
    number: index + 1,
    range: weekRanges[index],
    amount: moneyFromCents(amount),
    height: `${Number(amount * 8600n / maximum) / 100}%`,
  }))
})
const trendScale = computed(() => Math.max(1, ...(statistics.value?.trend.flatMap(row =>
  [Math.abs(Number(row.income)), Math.abs(Number(row.netExpense))],
) ?? [])))

function amountLabel(value: string) {
  return props.amountsHidden ? '••••' : money(value)
}

function barWidth(amount: string, scale: number) {
  return `${Math.abs(Number(amount)) / scale * 100}%`
}

watch([month, () => props.ledger.id, () => props.mode, reload, () => props.recordRevision],
  async ([value, ledgerId, mode], previous, cleanup) => {
    const pending = new AbortController()
    cleanup(() => pending.abort())
    if (value !== previous[0] || ledgerId !== previous[1] || mode !== previous[2]) {
      overview.value = undefined
      statistics.value = undefined
      selectedWeek.value = 0
    }
    loadError.value = ''
    if (!/^[1-9]\d{3}-(0[1-9]|1[0-2])$/.test(value)) {
      refreshing.value = false
      return
    }
    refreshing.value = true
    const path = `/ledgers/${ledgerId}/${mode}?month=${encodeURIComponent(value)}`
    try {
      if (mode === 'overview') {
        const response = await api<Overview>(path, { signal: pending.signal })
        if (!pending.signal.aborted) overview.value = response
      } else {
        const response = await api<Statistics>(path, { signal: pending.signal })
        if (!pending.signal.aborted) statistics.value = response
      }
    } catch (failure) {
      if (pending.signal.aborted) return
      if (failure instanceof ApiError && failure.status === 401) emit('expired')
      else loadError.value = describeError(failure)
    } finally {
      if (!pending.signal.aborted) refreshing.value = false
    }
  }, { immediate: true })
</script>

<template>
  <section class="analysis-page" :aria-label="isHome ? '账本首页' : '消费报表'">
    <header :class="isHome ? 'home-cover' : 'report-header analysis-between'">
      <div v-if="isHome" class="analysis-between home-brand">
        <span>LifeLedger</span>
        <button type="button" class="analysis-icon" aria-label="通知" @click="emit('notifications')">
          <AppIcon name="bell" />
        </button>
      </div>
      <h1 v-else>消费报表</h1>

      <div class="analysis-between period-row">
        <h1 v-if="isHome">{{ ledger.name }}</h1>
        <label class="record-month analysis-period" :title="month">
          <span class="sr-only">统计月份</span>
          <span aria-hidden="true">{{ month ? Number(month.slice(5)) + '月' : '统计月份' }}</span>
          <AppIcon name="calendar" />
          <input v-model="month" type="month" required min="1000-01" max="9999-12" />
        </label>
      </div>

      <div v-if="isHome" class="home-balance">
        <div class="balance-label">
          <span>月度净支出</span>
          <button type="button" class="analysis-icon" :aria-label="amountsHidden ? '显示金额' : '隐藏金额'"
            @click="emit('privacy')">
            <AppIcon :name="amountsHidden ? 'eye-off' : 'eye'" />
          </button>
        </div>
        <p class="analysis-figure">
          <template v-if="summary && !amountsHidden"><span class="currency">¥</span>{{ money(summary.netExpense).slice(1) }}</template>
          <template v-else>{{ summary ? '••••••' : '—' }}</template>
        </p>
        <div class="analysis-between income-line">
          <p>收入 <strong>{{ summary ? amountLabel(summary.income) : '—' }}</strong></p>
          <button type="button" class="analysis-icon" :disabled="refreshing || !month" aria-label="刷新统计"
            @click="reload++"><AppIcon name="refresh" /></button>
        </div>
      </div>
    </header>

    <div :class="{ 'home-paper': isHome }">
      <div v-if="loadError" class="error analysis-between">
        <p role="alert">{{ loadError }}</p>
        <button type="button" class="quiet" @click="reload++">重试</button>
      </div>
      <p v-if="refreshing" class="finance-load-state muted" role="status">
        <span class="loading-indicator" aria-hidden="true"></span>{{ summary ? '正在刷新统计…' : '正在加载统计…' }}
      </p>

      <template v-if="isHome">
        <section v-if="overview" aria-labelledby="overview-budget">
          <h2 id="overview-budget" class="sr-only">月度预算</h2>
          <button type="button" class="budget-link" @click="emit('budgets')">
            <span class="analysis-between budget-heading">
              <span>月度预算</span>
              <AppIcon name="chevron" />
            </span>
            <template v-if="totalBudget">
              <span class="budget-remaining-value">
                <strong>{{ amountsHidden ? '••••' : totalBudget.difference }}</strong>
                <span>{{ amountsHidden ? '金额已隐藏' : totalBudget.status }}</span>
              </span>
              <span class="budget-rail" aria-hidden="true">
                <i :class="{ warning: totalBudget.percent >= 80n, reached: totalBudget.percent >= 100n }"
                  :style="{ width: amountsHidden ? '0%' : totalBudget.progress + '%' }"></i>
              </span>
              <span class="analysis-between budget-foot">
                <span>{{ amountLabel(totalBudget.spent) }} / {{ amountLabel(totalBudget.limit) }}</span>
                <span v-if="!amountsHidden" :class="{ warning: totalBudget.percent >= 80n, reached: totalBudget.percent >= 100n }">
                  {{ totalBudget.percent }}%
                </span>
              </span>
            </template>
            <span v-else class="budget-empty">设置总预算</span>
          </button>
        </section>

        <section class="recent-section" aria-labelledby="overview-records">
          <header class="analysis-between analysis-section-head">
            <h2 id="overview-records">最近交易</h2>
            <button v-if="records.length" type="button" class="analysis-link" aria-label="查看全部交易"
              @click="emit('records')">全部 <AppIcon name="chevron" /></button>
          </header>
          <ol v-if="recentRecords.length" class="records recent-list">
            <li v-for="record in recentRecords" :key="record.id">
              <RecordRow :record="record" :account-names="accountNames" :category-names="categoryNames"
                :time-label="recordTime.format(new Date(record.occurredAt))" :busy="busy"
                :amounts-hidden="amountsHidden" :highlighted="record.id === savedRecordId" @edit="emit('record', $event)" />
            </li>
          </ol>
          <div v-else class="app-empty">
            <p>该月暂无交易</p>
            <button v-if="!canRecord" type="button" class="analysis-link" :disabled="busy"
              @click="emit('setup')">设置账户与分类</button>
          </div>
        </section>
      </template>

      <template v-else>
        <section v-if="statistics" class="report-total" aria-label="月度统计">
          <p class="report-label">月度净支出</p>
          <p class="analysis-figure">
            <template v-if="!amountsHidden"><span class="currency">¥</span>{{ money(statistics.netExpense).slice(1) }}</template>
            <template v-else>••••••</template>
          </p>
          <p class="report-label report-income">收入 <strong>{{ amountLabel(statistics.income) }}</strong></p>
        </section>

        <section v-if="statistics" class="analysis-section report-chart" :key="month" aria-labelledby="weekly-heading">
          <header class="analysis-between analysis-section-head">
            <h2 id="weekly-heading">每周净支出</h2>
            <p class="weekly-readout" aria-live="polite">
              第{{ weeks[selectedWeek].number }}周 · {{ amountsHidden ? '••••' : weeks[selectedWeek].amount }}
            </p>
          </header>
          <div class="week-bars" role="group" aria-label="每周净支出柱状图">
            <button v-for="(week, index) in weeks" :key="week.number" type="button"
              :aria-label="`第${week.number}周（${week.range}），${amountsHidden ? '金额已隐藏' : week.amount}`"
              :aria-pressed="selectedWeek === index" @click="selectedWeek = index">
              <span class="week-bar" :style="{ height: amountsHidden ? '0%' : week.height }" aria-hidden="true"></span>
            </button>
          </div>
          <div class="week-labels" aria-hidden="true">
            <span v-for="week in weeks" :key="week.number">第{{ week.number }}周</span>
          </div>
        </section>

        <section v-if="statistics" class="analysis-section" aria-labelledby="category-breakdown">
          <header class="analysis-between analysis-section-head"><h2 id="category-breakdown">消费分类</h2></header>
          <p v-if="!statistics.categories.length" class="report-label ranking-empty">该月暂无分类支出。</p>
          <ol v-else class="rank-list">
            <li v-for="category in statistics.categories" :key="category.categoryId" class="rank-row">
              <span class="rank-icon"><AppIcon name="expense" :category="categoryLabel(category.categoryId, categories)" /></span>
              <span>{{ categoryLabel(category.categoryId, categories) }}</span>
              <strong>{{ amountLabel(category.netExpense) }}</strong>
            </li>
          </ol>
        </section>

        <details v-if="statistics" class="analysis-section report-trend">
          <summary>月度趋势 <AppIcon name="chevron" /></summary>
          <p class="muted trend-key"><span>月度收入</span><span>月度净支出</span></p>
          <ul class="trend-list">
            <li v-for="row in statistics.trend" :key="row.month">
              <strong>{{ row.month }}</strong>
              <div class="trend-pair">
                <span class="finance-bar income-bar" aria-hidden="true">
                  <i :style="{ width: amountsHidden ? '0%' : barWidth(row.income, trendScale) }"></i>
                </span>
                <span class="finance-amount"><span class="sr-only">月度收入 </span>{{ amountLabel(row.income) }}</span>
                <span class="finance-bar" aria-hidden="true">
                  <i :style="{ width: amountsHidden ? '0%' : barWidth(row.netExpense, trendScale) }"></i>
                </span>
                <span class="finance-amount"><span class="sr-only">月度净支出 </span>{{ amountLabel(row.netExpense) }}</span>
              </div>
            </li>
          </ul>
        </details>

        <footer class="analysis-between report-footer" v-if="statistics">
          <p v-if="statistics.updatedAt">统计更新于
            <time :datetime="statistics.updatedAt">{{ displayTime(statistics.updatedAt, ledger.timeZone) }}</time>
          </p>
          <p v-else>该月暂无统计记录</p>
          <button type="button" class="analysis-link" :disabled="refreshing || !month" @click="reload++">刷新统计</button>
        </footer>
      </template>
    </div>
  </section>
</template>

<style scoped>
.analysis-page {
  overflow-wrap: anywhere;
}
.analysis-between {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: .65rem;
}
.home-cover {
  position: relative;
  isolation: isolate;
  overflow: hidden;
  padding: max(.85rem, env(safe-area-inset-top)) var(--page-gutter) 2.55rem;
  background: var(--black);
  color: #f8f7ef;
}
.home-cover::before {
  position: absolute;
  z-index: -1;
  inset: 23% -23% -49% 32%;
  content: "";
  opacity: .85;
  transform: rotate(-25deg);
  border-radius: 55%;
  background: repeating-radial-gradient(ellipse at 62% 65%, transparent 0 8px, #a4b57623 9px, transparent 10px 15px),
    radial-gradient(ellipse at 60% 72%, #606b3f72, transparent 62%);
  mask-image: linear-gradient(115deg, transparent 12%, black 45%, black 78%, transparent 100%);
}
.home-cover::after {
  position: absolute;
  z-index: -1;
  inset: 34% 0 0;
  content: "";
  background: linear-gradient(90deg, var(--black) 5%, #141b1614 98%);
}
.home-brand > span {
  font-size: 1.23rem;
  font-weight: 700;
  letter-spacing: -.06em;
}
.home-cover .period-row {
  margin-top: .45rem;
}
.home-cover h1 {
  color: #d6ddcd;
  font-size: .87rem;
  font-weight: 590;
  letter-spacing: 0;
}
.analysis-period {
  flex: none;
  min-height: 44px;
}
.home-cover .analysis-period {
  color-scheme: dark;
  border-color: #ffffff38;
  color: #ecf0e1;
}
.analysis-icon {
  display: grid;
  flex: 0 0 44px;
  place-items: center;
  width: 44px;
  min-height: 44px;
  padding: 0;
  border: 0;
  border-radius: 50%;
  background: transparent;
  color: inherit;
}
.home-cover .analysis-icon:hover:enabled {
  background: #eeeece20;
}
.balance-label {
  display: flex;
  align-items: center;
  gap: .1rem;
  margin-top: .6rem;
  color: #d4dbcb;
  font-size: .85rem;
}
.balance-label .app-icon, .income-line button .app-icon {
  width: 1rem;
  height: 1rem;
}
.analysis-figure {
  max-width: 100%;
  margin: 0;
  font-size: clamp(2.4rem, 12vw, 3.5rem);
  font-weight: 670;
  font-variant-numeric: tabular-nums lining-nums;
  letter-spacing: -.065em;
  line-height: 1.07;
}
.analysis-figure .currency {
  margin-inline-end: .085em;
  font-size: .61em;
  font-weight: 570;
  vertical-align: .1em;
}
.income-line {
  margin-top: .3rem;
  color: #d2dbca;
  font-size: .79rem;
}
.income-line strong {
  margin-inline-start: .35rem;
  color: #f1f3e8;
  font-size: .92rem;
  font-variant-numeric: tabular-nums;
}
.home-paper {
  position: relative;
  min-height: 19rem;
  margin-top: -1.1rem;
  padding: .85rem var(--page-gutter) 1.25rem;
  border-radius: 1.45rem 1.45rem 0 0;
  background: var(--paper);
}
.budget-link {
  display: block;
  width: 100%;
  padding: .55rem 0 1.2rem;
  border: 0;
  background: transparent;
  color: var(--ink);
  text-align: left;
}
.budget-heading, .analysis-section-head h2 {
  font-size: 1.07rem;
  font-weight: 700;
  letter-spacing: -.023em;
}
.budget-heading .app-icon {
  width: 1rem;
  height: 1rem;
}
.budget-remaining-value {
  display: flex;
  align-items: baseline;
  gap: .55rem;
  margin-top: .15rem;
}
.budget-remaining-value strong {
  font-size: 1.82rem;
  font-variant-numeric: tabular-nums;
  letter-spacing: -.038em;
}
.budget-remaining-value > span, .budget-empty {
  color: var(--muted);
  font-size: .79rem;
}
.budget-empty {
  display: block;
  margin-top: .55rem;
}
.budget-rail {
  display: block;
  height: 5px;
  margin: .55rem 0 .45rem;
  overflow: hidden;
  border-radius: 1rem;
  background: #dde1d1;
}
.budget-rail > i {
  display: block;
  height: 100%;
  border-radius: inherit;
  background: var(--olive);
  transform-origin: left;
  animation: extend-budget 420ms var(--ease-out) both;
}
@keyframes extend-budget {
  from { transform: scaleX(.22); opacity: .42; }
}
.budget-foot {
  color: var(--muted);
  font-size: .74rem;
  font-variant-numeric: tabular-nums;
}
.budget-rail > .warning { background: #94651c; }
.budget-rail > .reached { background: #9f3d37; }
.budget-foot .warning { color: #805416; }
.budget-foot .reached { color: #9f3d37; }
.recent-section, .analysis-section {
  border-top: 1px solid var(--line);
}
.analysis-section-head {
  min-height: 49px;
}
.recent-section .analysis-section-head {
  min-height: 55px;
}
.analysis-link {
  display: inline-flex;
  align-items: center;
  flex: none;
  gap: .15rem;
  padding: 0;
  border: 0;
  background: transparent;
  color: var(--olive);
  font-size: .78rem;
  font-weight: 650;
}
.analysis-link .app-icon {
  width: .88rem;
  height: .88rem;
}
.recent-list {
  margin: 0;
  border: 0;
}
.recent-list :deep(.record-row) {
  min-height: 67px;
}
.report-header {
  min-height: 67px;
  margin-bottom: .2rem;
}
.report-header h1 {
  font-size: clamp(1.8rem, 8vw, 2rem);
  letter-spacing: -.05em;
}
.report-total {
  padding-bottom: 1rem;
}
.report-label, .weekly-readout {
  color: var(--muted);
  font-size: .8rem;
}
.report-income {
  margin-top: .35rem;
}
.report-income strong {
  margin-left: .25rem;
  color: var(--ink);
  font-variant-numeric: tabular-nums;
}
.weekly-readout {
  text-align: right;
  font-variant-numeric: tabular-nums;
}
.report-chart {
  padding-bottom: 1rem;
}
.week-bars, .week-labels {
  display: grid;
  grid-template-columns: repeat(4, minmax(0, 1fr));
  padding-inline: .2rem;
}
.week-bars {
  height: 135px;
  border-bottom: 1px solid #ced2c3;
  background: repeating-linear-gradient(to top, transparent 0 calc(33.33% - 1px), var(--line) calc(33.33% - 1px) 33.33%);
}
.week-bars button {
  display: flex;
  align-items: flex-end;
  justify-content: center;
  padding: 0;
  border: 0;
  background: transparent;
}
.week-bars button:active:not(:disabled) {
  transform: none;
}
.week-bar {
  width: clamp(20px, 8vw, 37px);
  min-height: 2px;
  border-radius: .38rem .38rem 0 0;
  background: #53624c;
  transform-origin: bottom;
  transition: height 330ms var(--ease-out), background 180ms;
  animation: rise 420ms var(--ease-out) both;
}
.week-bars button[aria-pressed="true"] .week-bar {
  background: var(--lime);
  box-shadow: inset 0 0 0 1px #a7bc49;
}
@keyframes rise {
  from { transform: scaleY(0); opacity: .35; }
}
.week-labels {
  margin-top: .45rem;
  text-align: center;
  color: var(--muted);
  font-size: .69rem;
}
.rank-list {
  padding: 0;
  margin: 0;
  list-style: none;
}
.rank-row {
  display: grid;
  grid-template-columns: 2rem minmax(0, 1fr) auto;
  align-items: center;
  gap: .7rem;
  min-height: 49px;
}
.rank-row + .rank-row {
  border-top: 1px solid var(--line);
}
.rank-row strong {
  font-variant-numeric: tabular-nums;
}
.rank-icon {
  display: grid;
  place-items: center;
  width: 2rem;
  height: 2rem;
  border-radius: .65rem;
  background: #e8e9df;
  color: #46533f;
}
.rank-icon .app-icon {
  width: 1.05rem;
  height: 1.05rem;
}
.ranking-empty {
  margin-bottom: 1.15rem;
}
.report-trend {
  margin-top: .85rem;
}
.report-trend summary {
  display: flex;
  align-items: center;
  justify-content: space-between;
  min-height: 49px;
  cursor: pointer;
  font-weight: 690;
}
.report-trend summary::-webkit-details-marker {
  display: none;
}
.report-trend summary .app-icon {
  width: .95rem;
}
.report-trend[open] summary .app-icon {
  transform: rotate(90deg);
}
.report-footer {
  border-top: 1px solid var(--line);
  color: var(--muted);
  font-size: .74rem;
}
@media (prefers-reduced-motion: reduce) {
  .budget-rail > i, .week-bar { animation: none; transition: none; }
}
</style>
