<script setup lang="ts">
import { computed, nextTick, onMounted, onUnmounted, ref, watch } from 'vue'
import { api, ApiError, describeError, restoreSession, signIn } from './api'
import type { Account, Category, CategoryType, Ledger, LedgerRecord, RecordFields, RecordType } from './api'
import AnalysisView from './AnalysisView.vue'
import AppIcon from './AppIcon.vue'
import BudgetView from './BudgetView.vue'
import NotificationCenter from './NotificationCenter.vue'
import RecordEditor from './RecordEditor.vue'
import RecordRow from './RecordRow.vue'
import StatementImport from './StatementImport.vue'
import TaskSheet from './TaskSheet.vue'
import { amountInCents, currentMonth, moneyFromCents } from './reports'

const state = ref<'restoring' | 'unavailable' | 'guest' | 'ready'>('restoring')
const register = ref(false)
const username = ref('')
const password = ref('')
type Page = 'overview' | 'records' | 'statistics' | 'profile' | 'setup' | 'import' | 'notifications'
const page = ref<Page>('overview')
const pageOrder: Record<Page, number> = { overview: 0, records: 1, statistics: 2, profile: 3, setup: 4, import: 4, notifications: 4 }
const direction = ref(1)
watch(page, (next, previous) => {
  direction.value = pageOrder[next] >= pageOrder[previous] ? 1 : -1
}, { flush: 'sync' })
const reportMonth = ref('')
const budgetMonth = ref('')
const budgetOpen = ref(false)
const budgetSession = ref(0)
const importUploading = ref(false)
const error = ref('')
const busy = ref(false)
const ledgers = ref<Ledger[]>([])
const selected = ref('')
const accounts = ref<Account[]>([])
const categories = ref<Category[]>([])
const records = ref<LedgerRecord[]>([])
const ledgerName = ref('')
const accountName = ref('')
const categoryName = ref('')
const categoryType = ref<CategoryType>('EXPENSE')
const typeFilter = ref<RecordType | ''>('')
const accountFilter = ref('')
const categoryFilter = ref('')
const fromFilter = ref('')
const toFilter = ref('')
const recordMonth = ref('')
const searchOpen = ref(false)
const searchQuery = ref('')
const recordSearch = ref<HTMLInputElement>()
const searchToggle = ref<HTMLButtonElement>()
const amountsHidden = ref(localStorage.getItem('lifeledger.amountsHidden') === 'true')
const savedRecordId = ref<string>()
const recordRevision = ref(0)
const notice = ref('')
let noticeTimer: ReturnType<typeof setTimeout>
onUnmounted(() => clearTimeout(noticeTimer))
const editor = ref<{ record?: LedgerRecord; refundFor?: LedgerRecord; error: string; conflict: boolean }>()
const refundedExpenses = computed(() => new Set(records.value.flatMap(record =>
  record.type === 'REFUND' ? [record.originalRecordId] : [],
)))
const draftKeys = new Map<string, string>()
const currentLedger = computed(() => ledgers.value.find(ledger => ledger.id === selected.value))
const hasFilters = computed(() => Boolean(typeFilter.value || accountFilter.value || categoryFilter.value
  || fromFilter.value || toFilter.value || recordMonth.value || searchQuery.value.trim()))
const recordDay = new Intl.DateTimeFormat('sv-SE', {
  timeZone: 'Asia/Shanghai', year: 'numeric', month: '2-digit', day: '2-digit',
})
const dateHeading = new Intl.DateTimeFormat('zh-CN', { timeZone: 'Asia/Shanghai', month: 'long', day: 'numeric' })
const monthRecords = computed(() => recordMonth.value ? records.value.filter(record =>
  recordDay.format(new Date(record.occurredAt)).startsWith(recordMonth.value)) : records.value)
const recordTotals = computed(() => {
  let income = 0n
  let expense = 0n
  for (const record of monthRecords.value) {
    if (record.type === 'INCOME') income += amountInCents(record.amount)
    if (record.type === 'EXPENSE') expense += amountInCents(record.amount)
  }
  return { income, expense }
})
const listedRecords = computed(() => {
  const from = fromFilter.value ? Date.parse(fromFilter.value + '+08:00') : Number.NEGATIVE_INFINITY
  const to = toFilter.value ? Date.parse(toFilter.value + '+08:00') : Number.POSITIVE_INFINITY
  const query = searchQuery.value.trim().toLocaleLowerCase()
  return monthRecords.value.filter(record => {
    const time = Date.parse(record.occurredAt)
    return (!typeFilter.value || record.type === typeFilter.value)
      && (!accountFilter.value || record.accountId === accountFilter.value || record.toAccountId === accountFilter.value)
      && (!categoryFilter.value || record.categoryId === categoryFilter.value)
      && time >= from && time < to
      && (!query || [record.note, accountNames.value.get(record.accountId), accountNames.value.get(record.toAccountId ?? ''),
        categoryNames.value.get(record.categoryId ?? '')]
        .some(value => value?.toLocaleLowerCase().includes(query)))
  })
})
const listedDays = computed(() => {
  const groups = new Map<string, LedgerRecord[]>()
  for (const record of listedRecords.value) {
    const day = recordDay.format(new Date(record.occurredAt))
    const entries = groups.get(day)
    if (entries) entries.push(record)
    else groups.set(day, [record])
  }
  return groups
})
const canRecord = computed(() => accounts.value.length >= 2 || Boolean(accounts.value.length && categories.value.length))
const accountNames = computed(() => new Map(accounts.value.map(account => [account.id, account.name])))
const categoryNames = computed(() => new Map(categories.value.map(category => [category.id, category.name])))
const dateLabel = new Intl.DateTimeFormat('zh-CN', {
  timeZone: 'Asia/Shanghai', hour: '2-digit', minute: '2-digit', hourCycle: 'h23',
})

function toggleAmounts() {
  amountsHidden.value = !amountsHidden.value
  localStorage.setItem('lifeledger.amountsHidden', String(amountsHidden.value))
}

async function toggleSearch() {
  searchOpen.value = !searchOpen.value
  if (!searchOpen.value) searchQuery.value = ''
  await nextTick()
  if (searchOpen.value) recordSearch.value!.focus()
  else searchToggle.value!.focus()
}

function leavePage(element: Element) {
  (element as HTMLElement).inert = true
  element.setAttribute('aria-hidden', 'true')
}

function showSaved(id: string) {
  clearTimeout(noticeTimer)
  savedRecordId.value = id
  notice.value = '已保存'
  noticeTimer = setTimeout(() => {
    notice.value = ''
    savedRecordId.value = undefined
  }, 2400)
}

const ledgerPath = (id: string, collection: string) => `/ledgers/${id}/${collection}`

async function run(action: () => Promise<void>, onError?: (failure: unknown) => void) {
  if (busy.value) return
  busy.value = true
  error.value = ''
  try {
    await action()
  } catch (failure) {
    if (state.value === 'ready' && failure instanceof ApiError && failure.status === 401) {
      state.value = 'guest'
      editor.value = undefined
      error.value = describeError(failure)
    } else if (onError) {
      onError(failure)
    } else {
      error.value = describeError(failure)
    }
  } finally {
    busy.value = false
  }
}

async function loadLedger(id: string) {
  const [nextAccounts, nextCategories, nextRecords] = await Promise.all([
    api<Account[]>(ledgerPath(id, 'accounts')),
    api<Category[]>(ledgerPath(id, 'categories')),
    api<LedgerRecord[]>(ledgerPath(id, 'records')),
  ])
  selected.value = id
  accounts.value = nextAccounts
  categories.value = nextCategories
  records.value = nextRecords
  clearFilters()
}

function clearFilters() {
  typeFilter.value = ''
  accountFilter.value = ''
  categoryFilter.value = ''
  fromFilter.value = ''
  toFilter.value = ''
  recordMonth.value = ''
  searchQuery.value = ''
}

async function enter() {
  const nextLedgers = await api<Ledger[]>('/ledgers')
  if (nextLedgers.length) {
    const last = sessionStorage.getItem('lifeledger.activeLedger')
    const initial = nextLedgers.find(ledger => ledger.id === last) ?? nextLedgers[0]
    await loadLedger(initial.id)
  } else {
    selected.value = ''
    accounts.value = []
    categories.value = []
    records.value = []
  }
  ledgers.value = nextLedgers
  page.value = 'overview'
  reportMonth.value = currentLedger.value ? currentMonth(currentLedger.value.timeZone) : ''
  state.value = 'ready'
}

async function initialize() {
  state.value = 'restoring'
  await run(async () => {
    if (await restoreSession()) await enter()
    else state.value = 'guest'
  }, failure => {
    state.value = 'unavailable'
    error.value = describeError(failure)
  })
}

onMounted(initialize)

function changeAuthMode() {
  register.value = !register.value
  error.value = ''
}

function authenticate() {
  return run(async () => {
    try {
      await signIn(username.value, password.value, register.value)
    } catch (failure) {
      if (failure instanceof ApiError && failure.status === 401) {
        error.value = '用户名或密码不正确。'
        return
      }
      throw failure
    }
    password.value = ''
    await enter()
  })
}

function chooseLedger(event: Event) {
  const select = event.currentTarget as HTMLSelectElement
  const id = select.value
  select.value = selected.value
  return run(async () => {
    await loadLedger(id)
    reportMonth.value = currentMonth(currentLedger.value!.timeZone)
    sessionStorage.setItem('lifeledger.activeLedger', id)
  })
}

function addLedger() {
  return run(async () => {
    const ledger = await api<Ledger>('/ledgers', { method: 'POST', body: { name: ledgerName.value } })
    ledgers.value = [ledger, ...ledgers.value]
    ledgerName.value = ''
    await loadLedger(ledger.id)
    reportMonth.value = currentMonth(ledger.timeZone)
    sessionStorage.setItem('lifeledger.activeLedger', ledger.id)
  })
}

function addAccount() {
  return run(async () => {
    const account = await api<Account>(ledgerPath(selected.value, 'accounts'), {
      method: 'POST', body: { name: accountName.value },
    })
    accounts.value = [account, ...accounts.value]
    accountName.value = ''
  })
}

function addCategory() {
  return run(async () => {
    const category = await api<Category>(ledgerPath(selected.value, 'categories'), {
      method: 'POST', body: { name: categoryName.value, type: categoryType.value },
    })
    categories.value = [category, ...categories.value]
    categoryName.value = ''
  })
}

function showEditor(record?: LedgerRecord) {
  draftKeys.clear()
  editor.value = { record, error: '', conflict: false }
}

function startRefund(original: LedgerRecord) {
  draftKeys.clear()
  editor.value = { refundFor: original, error: '', conflict: false }
}

function refreshRecords() {
  return run(async () => {
    records.value = await api<LedgerRecord[]>(ledgerPath(selected.value, 'records'))
  })
}

function showRecords() {
  const open = page.value !== 'records'
  if (page.value === 'import' || page.value === 'overview') {
    clearFilters()
    if (page.value === 'overview') recordMonth.value = reportMonth.value
  }
  page.value = 'records'
  if (open && currentLedger.value) void refreshRecords()
}

function showOverview() {
  if (page.value !== 'overview' && currentLedger.value) void refreshRecords()
  page.value = 'overview'
}

function showCurrentBudgets() {
  if (!currentLedger.value) {
    page.value = 'setup'
    return
  }
  budgetMonth.value = reportMonth.value || currentMonth(currentLedger.value.timeZone)
  budgetSession.value++
  budgetOpen.value = true
}

function sessionExpired() {
  state.value = 'guest'
  editor.value = undefined
  budgetOpen.value = false
  error.value = '登录已失效，请重新登录。'
}

function closeEditor() {
  const conflict = editor.value?.conflict
  editor.value = undefined
  if (conflict) void refreshRecords()
}

function editorFailure(failure: unknown) {
  const active = editor.value!
  active.error = describeError(failure)
  active.conflict = failure instanceof ApiError && (failure.code === 'VERSION_CONFLICT' || failure.status === 404)
}

function saveRecord(fields: RecordFields) {
  const active = editor.value!
  active.error = ''
  return run(async () => {
    const list = ledgerPath(selected.value, 'records')
    if (active.record) {
      const saved = await api<LedgerRecord>(`/records/${active.record.id}`, {
        method: 'PUT', body: { ...fields, version: active.record.version },
      })
      records.value = sortRecords(records.value.map(record => record.id === saved.id ? saved : record))
      showSaved(saved.id)
    } else {
      const fingerprint = JSON.stringify(fields)
      const key = draftKeys.get(fingerprint) ?? crypto.randomUUID()
      draftKeys.set(fingerprint, key)
      const saved = await api<LedgerRecord>(list, { method: 'POST', body: fields, key })
      records.value = sortRecords([saved, ...records.value.filter(record => record.id !== saved.id)])
      clearFilters()
      const savedMonth = recordDay.format(new Date(saved.occurredAt)).slice(0, 7)
      if (page.value === 'overview' && reportMonth.value !== savedMonth) page.value = 'records'
      showSaved(saved.id)
    }
    recordRevision.value++
    editor.value = undefined
  }, editorFailure)
}

function sortRecords(items: LedgerRecord[]) {
  // ISO timestamps may omit fractions. Pad the fraction so string order retains microseconds.
  const key = (time: string) => time.replace(/(?:\.([0-9]+))?Z$/, (_, fraction = '') => '.' + fraction.padEnd(6, '0'))
  return items.sort((left, right) => {
    const time = key(right.occurredAt).localeCompare(key(left.occurredAt))
    return time || Number(BigInt(right.id) - BigInt(left.id))
  })
}

function removeRecord() {
  const active = editor.value!
  if (!confirm('确定删除这笔流水？')) return
  active.error = ''
  return run(async () => {
    const record = active.record!
    await api(`/records/${record.id}?version=${record.version}`, { method: 'DELETE' })
    records.value = records.value.filter(item => item.id !== record.id)
    recordRevision.value++
    editor.value = undefined
  }, editorFailure)
}
</script>

<template>
  <main v-if="state !== 'ready'" class="auth-layout">
    <section class="auth-shell">
      <div class="auth-brand">
        <span class="brand">LifeLedger</span>
      </div>
      <div class="auth-content">
        <template v-if="state === 'restoring'">
          <p role="status">正在恢复会话…</p>
        </template>
        <template v-else-if="state === 'unavailable'">
          <h1>暂时无法打开账本</h1>
          <p role="alert" class="error">{{ error }}</p>
          <button class="primary" @click="initialize">重新加载</button>
        </template>
        <template v-else>
          <h1>{{ register ? '注册账本账号' : '登录账本' }}</h1>
          <form class="auth-form" @submit.prevent="authenticate">
            <label>用户名
              <input v-model.trim="username" autocomplete="username" required maxlength="32"
                :pattern="register ? '[A-Za-z0-9_]{3,32}' : undefined"
                :placeholder="register ? '3–32 位字母、数字或下划线' : '输入用户名'" />
            </label>
            <label>密码
              <input v-model="password" type="password" required
                :autocomplete="register ? 'new-password' : 'current-password'"
                :minlength="register ? 10 : undefined" :placeholder="register ? '至少 10 个字符' : '输入密码'" />
            </label>
            <p v-if="error" class="error" role="alert">{{ error }}</p>
            <button class="primary" :disabled="busy">{{ register ? '注册并登录' : '登录' }}</button>
          </form>
          <button type="button" class="quiet auth-switch" :disabled="busy" @click="changeAuthMode">
            {{ register ? '已有账号，去登录' : '注册账号' }}
          </button>
        </template>
      </div>
    </section>
  </main>

  <div v-else class="workspace">
    <div class="workspace-views" :class="{ 'backwards': direction < 0 }">
      <Transition name="view-slide" @before-leave="leavePage">
        <main :key="page" class="workspace-main" :class="{ 'workspace-home': page === 'overview' }">
          <p v-if="error" class="error workspace-error" role="alert">{{ error }}</p>
          <AnalysisView v-if="(page === 'overview' || page === 'statistics') && currentLedger"
            :key="selected" v-model:month="reportMonth" :ledger="currentLedger" :mode="page"
            :categories="categories" :records="records" :can-record="canRecord" :busy="busy"
            :account-names="accountNames" :category-names="categoryNames"
            :amounts-hidden="amountsHidden" :saved-record-id="savedRecordId" :record-revision="recordRevision"
            @expired="sessionExpired" @record="showEditor" @records="showRecords"
            @budgets="showCurrentBudgets" @setup="page = 'setup'" @privacy="toggleAmounts" @notifications="page = 'notifications'" />
          <NotificationCenter v-else-if="page === 'notifications'" :ledgers="ledgers" :amounts-hidden="amountsHidden" @expired="sessionExpired" />
          <section v-else-if="page === 'overview' || page === 'statistics'"
            class="empty" aria-labelledby="ledger-empty">
            <h1 id="ledger-empty">{{ page === 'overview' ? '账本概览' : '消费报表' }}</h1>
            <button type="button" class="quiet" @click="page = 'setup'">创建账本</button>
          </section>
          <section v-else-if="page === 'records'" class="records-view" aria-labelledby="records-heading">
            <div class="v2-page-head">
              <h1 id="records-heading">流水</h1>
              <button v-if="currentLedger" ref="searchToggle" type="button" class="icon-button" :aria-expanded="searchOpen"
                :aria-label="searchOpen ? '关闭搜索' : '搜索交易'" @click="toggleSearch">
                <AppIcon :name="searchOpen ? 'close' : 'search'" />
              </button>
            </div>
            <template v-if="currentLedger">
              <input v-if="searchOpen" ref="recordSearch" v-model="searchQuery" class="record-search" type="search"
                aria-label="搜索交易" placeholder="搜索备注、分类或账户" @keydown.esc.stop="toggleSearch" />
              <div class="record-filters">
                <label class="record-month"><span class="sr-only">流水月份</span>
                  <span aria-hidden="true">{{ recordMonth ? Number(recordMonth.slice(5)) + '月' : '全部月份' }}</span>
                  <AppIcon name="calendar" />
                  <input v-model="recordMonth" type="month" min="1000-01" max="9999-12"
                    @change="fromFilter = ''; toFilter = ''" />
                </label>
                <label><span class="sr-only">筛选分类</span>
                  <select v-model="categoryFilter" :class="{ 'active-filter': categoryFilter }">
                    <option value="">全部分类</option>
                    <option v-for="category in categories" :key="category.id" :value="category.id">{{ category.name }}</option>
                  </select>
                </label>
                <label><span class="sr-only">筛选账户</span>
                  <select v-model="accountFilter" :class="{ 'active-filter': accountFilter }">
                    <option value="">全部账户</option>
                    <option v-for="account in accounts" :key="account.id" :value="account.id">{{ account.name }}</option>
                  </select>
                </label>
              </div>
              <dl class="record-totals">
                <div><dt>支出</dt><dd>{{ amountsHidden ? '••••' : moneyFromCents(recordTotals.expense) }}</dd></div>
                <div><dt>收入</dt><dd>{{ amountsHidden ? '••••' : moneyFromCents(recordTotals.income) }}</dd></div>
              </dl>
              <details class="advanced-filters">
                <summary>更多筛选</summary>
                <div class="filter-grid">
                  <label>流水类型
                    <select v-model="typeFilter">
                      <option value="">全部类型</option><option value="EXPENSE">支出</option><option value="INCOME">收入</option><option value="TRANSFER">转账</option><option value="REFUND">退款</option>
                    </select>
                  </label>
                  <label>开始时间（北京时间）<input v-model="fromFilter" type="datetime-local" @input="recordMonth = ''" /></label>
                  <label>结束时间（北京时间）<input v-model="toFilter" type="datetime-local" @input="recordMonth = ''" /></label>
                </div>
                <div class="finance-actions">
                  <button v-if="hasFilters && listedDays.size" type="button" class="quiet" @click="clearFilters">清除筛选</button>
                  <button type="button" class="quiet" :disabled="busy" @click="refreshRecords">刷新流水</button>
                </div>
              </details>
            </template>
            <template v-if="listedDays.size">
              <section v-for="[day, entries] in listedDays" :key="day" class="record-day">
                <h2><time :datetime="day">{{ dateHeading.format(new Date(entries[0].occurredAt)) }}</time></h2>
                <ol class="records">
                  <li v-for="record in entries" :key="record.id">
                    <RecordRow :record="record" :account-names="accountNames" :category-names="categoryNames"
                      :time-label="dateLabel.format(new Date(record.occurredAt))" :busy="busy"
                      :amounts-hidden="amountsHidden" :highlighted="record.id === savedRecordId" @edit="showEditor" />
                  </li>
                </ol>
              </section>
            </template>
            <div v-else class="empty">
              <h2>{{ hasFilters ? '没有匹配的流水' : '还没有流水' }}</h2>
              <p v-if="!currentLedger">先建一个账本，再添加账户和分类。</p>
              <p v-else-if="!canRecord">记录收支需要账户和分类，转账需要两个账户。</p>
              <button v-if="!canRecord" class="quiet" type="button" @click="page = 'setup'">前往账本设置</button>
              <button v-else-if="hasFilters" class="quiet" type="button" @click="clearFilters">清除筛选</button>
            </div>
          </section>

          <section v-else-if="page === 'profile'" class="profile-view" aria-labelledby="profile-heading">
            <header class="v2-page-head"><h1 id="profile-heading">我的</h1></header>
            <div class="profile-ledger">
              <span class="profile-avatar" aria-hidden="true">L</span>
              <label v-if="ledgers.length">个人账本
                <select :value="selected" :disabled="busy" aria-label="当前账本" @change="chooseLedger">
                  <option v-for="ledger in ledgers" :key="ledger.id" :value="ledger.id">{{ ledger.name }}</option>
                </select>
                <small>人民币</small>
              </label>
              <button v-else class="quiet" type="button" @click="page = 'setup'">创建账本</button>
            </div>
            <div class="profile-tools">
              <button type="button" @click="page = 'import'"><AppIcon name="file" />账单导入<AppIcon name="chevron" /></button>
              <button type="button" @click="showCurrentBudgets"><AppIcon name="budget" />月度预算<AppIcon name="chevron" /></button>
              <button type="button" @click="page = 'notifications'"><AppIcon name="bell" />通知<AppIcon name="chevron" /></button>
              <button type="button" @click="page = 'setup'"><AppIcon name="rows" />账户与分类<AppIcon name="chevron" /></button>
              <button type="button" :aria-pressed="amountsHidden" @click="toggleAmounts">
                <AppIcon :name="amountsHidden ? 'eye-off' : 'eye'" />{{ amountsHidden ? '显示金额' : '隐藏金额' }}<AppIcon name="chevron" />
              </button>
            </div>
          </section>
          <StatementImport v-else-if="page === 'import' && currentLedger" :key="selected" :ledger="currentLedger"
            :accounts="accounts" :categories="categories" :records="records" :amounts-hidden="amountsHidden"
            @view-records="showRecords" @expired="sessionExpired" @uploading="importUploading = $event" />
          <section v-else-if="page === 'import'" class="empty" aria-labelledby="import-empty">
            <h1 id="import-empty">账单导入</h1>
            <p>先创建账本，再上传 CSV。</p>
            <button class="quiet" type="button" @click="page = 'setup'">前往账本设置</button>
          </section>
          <section v-else class="setup-view" aria-labelledby="setup-heading">
            <h1 id="setup-heading">账本设置</h1>
            <section class="setup-section" aria-labelledby="ledger-heading">
              <h2 id="ledger-heading">账本</h2>
              <form class="setup-form" @submit.prevent="addLedger">
                <label>账本名称<input v-model.trim="ledgerName" required maxlength="100" placeholder="例如日常账本" /></label>
                <button class="primary" :disabled="busy">创建账本</button>
              </form>
            </section>
            <template v-if="currentLedger">
              <section class="setup-section" aria-labelledby="account-heading">
                <h2 id="account-heading">账户</h2>
                <form class="setup-form" @submit.prevent="addAccount">
                  <label>账户名称<input v-model.trim="accountName" required maxlength="100" placeholder="例如现金" /></label>
                  <button class="primary" :disabled="busy">添加账户</button>
                </form>
                <ul class="chips"><li v-for="account in accounts" :key="account.id">{{ account.name }}</li></ul>
              </section>
              <section class="setup-section" aria-labelledby="category-heading">
                <h2 id="category-heading">分类</h2>
                <form class="setup-form category-form" @submit.prevent="addCategory">
                  <label>分类名称<input v-model.trim="categoryName" required maxlength="100" placeholder="例如餐饮" /></label>
                  <label>分类类型
                    <select v-model="categoryType"><option value="EXPENSE">支出</option><option value="INCOME">收入</option></select>
                  </label>
                  <button class="primary" :disabled="busy">添加分类</button>
                </form>
                <ul class="chips"><li v-for="category in categories" :key="category.id">
                  <small>{{ category.type === 'EXPENSE' ? '支出' : '收入' }}</small> {{ category.name }}
                </li></ul>
              </section>
            </template>
          </section>
        </main>
      </Transition>
    </div>
    <nav class="view-nav" aria-label="账本功能">
      <button type="button" :disabled="importUploading" :aria-current="page === 'overview' ? 'page' : undefined" @click="showOverview"><AppIcon name="home" />首页</button>
      <button type="button" :disabled="importUploading" :aria-current="page === 'records' ? 'page' : undefined" @click="showRecords"><AppIcon name="rows" />流水</button>
      <button type="button" class="nav-add" :disabled="busy || importUploading" aria-label="记一笔"
        @click="canRecord ? showEditor() : page = 'setup'"><AppIcon name="plus" /></button>
      <button type="button" :disabled="importUploading" :aria-current="page === 'statistics' ? 'page' : undefined" @click="page = 'statistics'"><AppIcon name="chart" />报表</button>
      <button type="button" :disabled="importUploading" :aria-current="pageOrder[page] >= 3 ? 'page' : undefined" @click="page = 'profile'"><AppIcon name="user" />我的</button>
    </nav>
    <div class="save-notice-region" role="status">
      <Transition name="save-notice">
        <p v-if="notice" class="save-notice"><AppIcon name="check" />{{ notice }}</p>
      </Transition>
    </div>
    <TaskSheet v-if="currentLedger" v-model:open="budgetOpen" title="月度预算">
      <BudgetView v-if="budgetMonth" :key="`${selected}-${budgetSession}`" v-model:month="budgetMonth" :ledger="currentLedger"
        :categories="categories" :amounts-hidden="amountsHidden" @expired="sessionExpired" @saved="recordRevision++" />
    </TaskSheet>
    <Transition name="record-sheet" mode="out-in" @before-leave="leavePage">
      <RecordEditor v-if="editor" :key="editor.refundFor ? 'refund-' + editor.refundFor.id : editor.record?.id"
        :record="editor.record" :refund-for="editor.refundFor" :accounts="accounts" :categories="categories" :busy="busy"
        :amounts-hidden="amountsHidden"
        :expense-protected="editor.record?.type === 'EXPENSE' && refundedExpenses.has(editor.record.id)"
        @refund="startRefund"
        :error="editor.error" :conflict="editor.conflict" @close="closeEditor" @submit="saveRecord" @remove="removeRecord" />
    </Transition>
  </div>
</template>
