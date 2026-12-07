<script setup lang="ts">
import { computed, onMounted, onUnmounted, ref } from 'vue'
import { ApiError, describeError } from './api'
import type { Account, Category, Ledger, LedgerRecord, RecordType } from './api'
import AppIcon from './AppIcon.vue'
import ImportRowEditor from './ImportRowEditor.vue'
import TaskSheet from './TaskSheet.vue'
import { fetchImport, fetchPreview, fileErrors, rowErrors, submitImport, typeNames, uploadStatement } from './statementImport'
import type { ImportFields, ImportRow, ImportStatus, ImportTask, RowStatus } from './statementImport'

const props = defineProps<{ ledger: Ledger; accounts: Account[]; categories: Category[]; records: LedgerRecord[];
  amountsHidden?: boolean }>()
const emit = defineEmits<{ viewRecords: []; expired: []; uploading: [active: boolean] }>()

const storageKey = `lifeledger.import.${props.ledger.id}`
const session = new AbortController()
const rememberedTaskId = ref(sessionStorage.getItem(storageKey))
const task = ref<ImportTask>()
const file = ref<File>()
const fileInput = ref<HTMLInputElement>()
const taskFileName = ref('')
const reviewOpen = ref(false)
const resumeButton = ref<HTMLButtonElement>()
const rows = ref<ImportRow[]>([])
const loadedStatus = ref<ImportStatus>()
const checked = ref(new Set<number>())
const edits = ref(new Map<number, ImportFields>())
const editing = ref<number>()
const busy = ref(false)
const error = ref('')
const page = ref(0)
const pageSize = 25
const visibleRows = computed(() => rows.value.slice(page.value * pageSize, (page.value + 1) * pageSize))
const previewing = computed(() => task.value?.status === 'PREVIEW_READY')
const pending = computed(() => ['CREATED', 'PARSING', 'IMPORTING'].includes(task.value?.status ?? ''))
const isResult = computed(() => Boolean(task.value?.rowCount && !previewing.value && !pending.value))
const previewCounts = computed(() => {
  const counts = { READY: 0, POSSIBLE_DUPLICATE: 0, INVALID: 0 }
  for (const row of rows.value) {
    if (row.status === 'READY' || row.status === 'POSSIBLE_DUPLICATE' || row.status === 'INVALID') counts[row.status]++
  }
  return counts
})
const displayedFields = (row: ImportRow) => edits.value.get(row.lineNumber) ?? row.fields
const accountNames = computed(() => new Map(props.accounts.map(account => [account.id, account.name])))
const categoryNames = computed(() => new Map(props.categories.map(category => [category.id, category.name])))
const taskNames: Record<ImportStatus, string> = {
  CREATED: '等待解析', PARSING: '正在解析', PREVIEW_READY: '可以预览', IMPORTING: '正在入账',
  SUCCEEDED: '入账完成', PARTIAL_FAILED: '部分失败', FAILED: '导入失败',
}
const rowNames: Record<RowStatus, string> = {
  READY: '可导入', POSSIBLE_DUPLICATE: '疑似重复', INVALID: '待修正',
  PENDING: '待入账', IMPORTED: '已入账', FAILED: '入账失败', SKIPPED: '已跳过',
}
let timer: ReturnType<typeof setTimeout> | undefined

onMounted(() => {
  const id = rememberedTaskId.value
  if (id) void run(() => refresh(id))
})

onUnmounted(() => {
  session.abort()
  clearTimeout(timer)
})

async function run(action: () => Promise<void>) {
  if (busy.value) return
  clearTimeout(timer)
  busy.value = true
  error.value = ''
  try {
    await action()
  } catch (failure) {
    if (session.signal.aborted) return
    if (failure instanceof ApiError && failure.status === 401) {
      emit('expired')
      return
    }
    error.value = describeError(failure)
    if (failure instanceof ApiError && failure.status === 404 && !task.value) {
      sessionStorage.removeItem(storageKey)
      rememberedTaskId.value = null
    }
  } finally {
    busy.value = false
  }
}

async function refresh(id: string) {
  const next = await fetchImport(id, session.signal)
  if (session.signal.aborted) return
  if (['CREATED', 'PARSING', 'IMPORTING'].includes(next.status)) {
    task.value = next
    timer = setTimeout(() => { void run(() => refresh(id)) }, 650)
    return
  }
  const nextRows = next.rowCount ? await fetchPreview(id, session.signal) : []
  if (session.signal.aborted) return
  task.value = next
  if (loadedStatus.value !== next.status) {
    page.value = 0
    editing.value = undefined
    edits.value.clear()
    checked.value = new Set(next.status === 'PREVIEW_READY'
      ? nextRows.filter(row => row.status === 'READY').map(row => row.lineNumber)
      : [])
  } else {
    retainApplicableEdits(nextRows)
  }
  rows.value = nextRows
  loadedStatus.value = next.status
}

function retainApplicableEdits(nextRows: ImportRow[]) {
  const previous = new Map(rows.value.map(row => [row.lineNumber, row]))
  const applicable = new Set<number>()
  for (const row of nextRows) {
    const old = previous.get(row.lineNumber)
    if (old && row.status === old.status && JSON.stringify(row.fields) === JSON.stringify(old.fields)
        && (previewing.value ? ['READY', 'POSSIBLE_DUPLICATE', 'INVALID'].includes(row.status) : row.status === 'FAILED')) {
      applicable.add(row.lineNumber)
    }
  }
  for (const number of edits.value.keys()) {
    if (!applicable.has(number)) edits.value.delete(number)
  }
  for (const number of checked.value) {
    if (!applicable.has(number)) checked.value.delete(number)
  }
  if (editing.value != null && !applicable.has(editing.value)) editing.value = undefined
}

function references(fields: ImportFields) {
  if (fields.originalRecordId) return '原支出 #' + fields.originalRecordId
  const account = fields.accountId && (accountNames.value.get(fields.accountId) ?? fields.accountId)
  const to = fields.toAccountId && (accountNames.value.get(fields.toAccountId) ?? fields.toAccountId)
  const category = fields.categoryId && (categoryNames.value.get(fields.categoryId) ?? fields.categoryId)
  return [account, to && '→ ' + to, category && '· ' + category].filter(Boolean).join(' ')
}

function chooseFile(event: Event) {
  file.value = (event.currentTarget as HTMLInputElement).files?.[0]
  error.value = ''
}

function upload() {
  const selected = file.value
  if (!selected) return
  return run(async () => {
    if (!selected.name.toLowerCase().endsWith('.csv') || selected.size === 0) {
      error.value = '请选择非空的 CSV 文件。'
      return
    }
    if (selected.size > 10 * 1024 * 1024) {
      error.value = 'CSV 文件不能超过 10 MiB。'
      return
    }
    emit('uploading', true)
    let uploaded: ImportTask
    try {
      uploaded = await uploadStatement(props.ledger.id, selected, session.signal)
      sessionStorage.setItem(storageKey, uploaded.id)
      rememberedTaskId.value = uploaded.id
    } finally {
      emit('uploading', false)
    }
    file.value = undefined
    fileInput.value!.value = ''
    rows.value = []
    loadedStatus.value = undefined
    checked.value.clear()
    edits.value.clear()
    editing.value = undefined
    page.value = 0
    task.value = uploaded
    taskFileName.value = selected.name
    reviewOpen.value = true
    await refresh(uploaded.id)
  })
}

function selectable(row: ImportRow) {
  return previewing.value
    ? row.status === 'READY' || row.status === 'POSSIBLE_DUPLICATE'
      || row.status === 'INVALID' && edits.value.has(row.lineNumber)
    : row.status === 'FAILED'
}

function saveEdit(row: ImportRow, fields: ImportFields) {
  edits.value.set(row.lineNumber, fields)
  editing.value = undefined
}

function submit() {
  const active = task.value!
  const operation = previewing.value ? 'confirm' : 'retry'
  const selection = [...checked.value].map(lineNumber => ({ lineNumber, fields: edits.value.get(lineNumber) }))
  return run(async () => {
    task.value = await submitImport(active.id, operation, selection, session.signal)
    rows.value = []
    loadedStatus.value = undefined
    checked.value.clear()
    edits.value.clear()
    editing.value = undefined
    await refresh(active.id)
  })
}

function refreshCurrent() {
  const id = task.value?.id ?? rememberedTaskId.value
  if (id) void run(() => refresh(id))
}

function focusResume() {
  resumeButton.value?.focus({ preventScroll: true })
}

function changePage(offset: number) {
  page.value += offset
  editing.value = undefined
}

function downloadTemplate() {
  const header = 'occurredAt,type,amount,accountId,categoryId,toAccountId,originalRecordId,note\r\n'
  const url = URL.createObjectURL(new Blob(['\uFEFF', header], { type: 'text/csv;charset=utf-8' }))
  const link = document.createElement('a')
  link.href = url
  link.download = 'LifeLedger-账单模板.csv'
  link.click()
  setTimeout(() => URL.revokeObjectURL(url), 0)
}
</script>

<template>
  <section class="import-view" aria-labelledby="import-title">
    <header class="import-title">
      <h1 id="import-title">账单导入</h1>
      <p class="muted">{{ ledger.name }}</p>
    </header>
    <form class="csv-upload" @submit.prevent="upload">
      <label class="csv-picker">
        <span class="import-file-icon"><AppIcon name="file" /></span>
        <span>
          <strong>{{ file ? file.name : '选择 CSV 文件' }}</strong>
          <span class="muted">{{ file ? '点击可更换文件' : 'UTF-8 · 最多 10 MiB、10,000 条数据' }}</span>
        </span>
        <input ref="fileInput" class="sr-only" type="file" accept=".csv,text/csv" aria-label="选择 CSV 文件"
          :disabled="busy || pending" @change="chooseFile" />
      </label>
      <div class="import-actions">
        <button class="primary" :disabled="!file || busy || pending">{{ busy && file ? '正在上传…' : '上传并预览' }}</button>
        <button class="quiet" type="button" @click="downloadTemplate">下载 CSV 模板</button>
      </div>
    </form>
    <details v-if="accounts.length || categories.length" class="csv-references">
      <summary>查看填写 CSV 所需的账户和分类 ID</summary>
      <dl class="import-references">
        <template v-for="account in accounts" :key="'account-' + account.id">
          <dt>账户 · {{ account.name }}</dt><dd>{{ account.id }}</dd>
        </template>
        <template v-for="category in categories" :key="'category-' + category.id">
          <dt>{{ typeNames[category.type] }}分类 · {{ category.name }}</dt><dd>{{ category.id }}</dd>
        </template>
      </dl>
    </details>
    <section v-if="task" class="csv-recent" aria-labelledby="import-recent-title">
      <div>
        <h2 id="import-recent-title">最近一次导入</h2>
        <p class="muted" role="status">{{ taskNames[task.status] }}</p>
      </div>
      <button ref="resumeButton" type="button" class="quiet icon-action" @click="reviewOpen = true">
        {{ previewing ? '继续核对' : pending ? '查看进度' : '查看结果' }}<AppIcon name="chevron" />
      </button>
    </section>
    <div v-if="error && !reviewOpen" class="csv-error">
      <p class="error" role="alert">{{ error }}</p>
      <button v-if="rememberedTaskId" type="button" class="quiet"
        :disabled="busy" @click="refreshCurrent">刷新任务</button>
    </div>

    <TaskSheet v-model:open="reviewOpen" v-if="task"
      :title="previewing ? '导入预览' : pending ? '导入进度' : '导入结果'" @closed="focusResume">
      <section class="csv-review" :aria-busy="busy && !rows.length">
        <header class="csv-review-header">
          <span class="import-file-icon"><AppIcon name="file" /></span>
          <div>
            <h3>{{ taskFileName || 'CSV 账单' }}</h3>
            <p v-if="previewing" class="muted" role="status">
              {{ previewCounts.READY }} 笔可导入 · {{ previewCounts.POSSIBLE_DUPLICATE }} 笔疑似重复
              <template v-if="previewCounts.INVALID"> · {{ previewCounts.INVALID }} 笔待修正</template>
            </p>
            <p v-else class="muted" role="status">{{ taskNames[task.status] }}</p>
          </div>
        </header>
        <p v-if="error" class="error" role="alert">{{ error }}</p>
        <p v-if="task.errorCode" class="error" role="alert">{{ fileErrors[task.errorCode] ?? task.errorCode }}</p>
        <p v-if="pending" class="muted">可以离开此页，后台会继续处理。</p>
        <dl v-if="isResult || task.status === 'IMPORTING'" class="import-counts">
          <div><dt>已入账</dt><dd>{{ task.importedCount }}</dd></div>
          <div><dt>已跳过</dt><dd>{{ task.skippedCount }}</dd></div>
          <div><dt>失败</dt><dd>{{ task.failedCount }}</dd></div>
        </dl>
        <p v-if="previewing && previewCounts.POSSIBLE_DUPLICATE" class="csv-warning">请核对疑似重复的交易</p>

        <ol v-if="!pending && visibleRows.length" class="csv-rows">
          <li v-for="row in visibleRows" :key="row.lineNumber">
            <div class="csv-row-main">
              <label v-if="previewing || row.status === 'FAILED'" class="csv-check">
                <input v-model="checked" type="checkbox" :value="row.lineNumber" :disabled="busy || !selectable(row)"
                  :aria-label="`${previewing ? '导入' : '重试'}第 ${row.lineNumber} 行`" />
                <span>
                  <strong>{{ displayedFields(row).note || '第 ' + row.lineNumber + ' 行' }}</strong>
                  <small :class="{ 'csv-row-warning': !edits.has(row.lineNumber) && (row.errorCode || row.status === 'POSSIBLE_DUPLICATE') }">
                    {{ edits.has(row.lineNumber) ? '已修正' : rowNames[row.status] }}
                  </small>
                </span>
              </label>
              <div v-else class="csv-row-label">
                <strong>{{ displayedFields(row).note || '第 ' + row.lineNumber + ' 行' }}</strong>
                <small>{{ rowNames[row.status] }}</small>
              </div>
              <strong v-if="displayedFields(row).amount" class="csv-amount">
                <template v-if="amountsHidden">••••</template>
                <template v-else>¥{{ displayedFields(row).amount }}</template>
              </strong>
            </div>
            <div v-if="editing !== row.lineNumber" class="csv-row-details">
              <p class="muted">
                {{ typeNames[displayedFields(row).type as RecordType] ?? displayedFields(row).type }}
                <template v-if="displayedFields(row).occurredAt"> · {{ displayedFields(row).occurredAt }}</template>
              </p>
              <p v-if="displayedFields(row).accountId || displayedFields(row).originalRecordId" class="muted">
                {{ references(displayedFields(row)) }}
              </p>
              <p v-if="row.errorCode && !edits.has(row.lineNumber)" class="import-problem">
                {{ rowErrors[row.errorCode] ?? row.errorCode }}
              </p>
              <p v-if="row.recordId" class="muted">流水 #{{ row.recordId }}</p>
              <button v-if="previewing || row.status === 'FAILED'" type="button" class="quiet" :disabled="busy"
                :aria-label="`修正第 ${row.lineNumber} 行`" @click="editing = row.lineNumber">修正</button>
            </div>
            <ImportRowEditor v-else :row="row" :initial="edits.get(row.lineNumber) ?? row.fields"
              :accounts="accounts" :categories="categories" :records="records" :amounts-hidden="amountsHidden"
              @save="fields => saveEdit(row, fields)" @cancel="editing = undefined" />
          </li>
        </ol>

        <div v-if="!pending && rows.length > pageSize" class="import-actions import-pagination">
          <button type="button" class="quiet" :disabled="page === 0" @click="changePage(-1)">上一页</button>
          <span>{{ page + 1 }} / {{ Math.ceil(rows.length / pageSize) }}</span>
          <button type="button" class="quiet" :disabled="(page + 1) * pageSize >= rows.length" @click="changePage(1)">下一页</button>
        </div>
        <button class="quiet csv-refresh" type="button" :disabled="busy" @click="refreshCurrent">刷新任务</button>
      </section>
      <template v-if="previewing || isResult && task.failedCount > 0 || task.importedCount" #footer>
        <div class="csv-footer">
          <template v-if="previewing || isResult && task.failedCount > 0">
            <span class="sr-only" role="status">已选 {{ checked.size }} 行</span>
            <button type="button" class="primary" :disabled="!!error || busy || !checked.size || editing != null" @click="submit">
              {{ previewing ? '确认导入 ' : '重试 ' }}{{ checked.size }} 笔
            </button>
          </template>
          <button v-if="task.importedCount" type="button" :class="task.failedCount ? 'quiet' : 'primary'"
            :disabled="busy" @click="emit('viewRecords')">查看流水</button>
        </div>
      </template>
    </TaskSheet>
  </section>
</template>

<style scoped>
.import-view, .csv-review { display: grid; gap: 14px; overflow-wrap: anywhere; }
.import-title { display: grid; gap: 3px; }
.csv-upload { display: grid; gap: 12px; }
.csv-picker, .csv-review-header { display: flex; align-items: center; gap: 12px; }
.csv-picker {
  position: relative;
  min-height: 78px;
  border: 1px dashed #a7ae9c;
  border-radius: 14px;
  padding: 12px;
  background: var(--surface);
  cursor: pointer;
}
.csv-picker:focus-within { outline: 3px solid var(--focus); outline-offset: 3px; }
.csv-picker:has(:disabled) { opacity: .65; cursor: default; }
.csv-picker .muted { display: block; margin-top: 3px; }
.import-file-icon {
  display: grid;
  flex: none;
  place-items: center;
  width: 41px;
  height: 41px;
  border-radius: 12px;
  color: var(--olive);
  background: #e7e9df;
}
.csv-references { border-block: 1px solid var(--line); padding-block: 12px; }
.csv-references summary { cursor: pointer; color: var(--olive); font-size: .9rem; }
.csv-recent { display: flex; justify-content: space-between; align-items: center; gap: 8px; }
.csv-recent .quiet { flex-shrink: 0; padding-inline: 9px 0; }
.csv-recent .app-icon { width: 15px; height: 15px; }
.csv-review-header h3 { margin: 0; font-size: 1rem; }
.csv-warning { padding: 9px 11px; border-radius: 8px; background: #f3e8d4; color: #704711; font-size: .85rem; }
.csv-rows { list-style: none; padding: 0; border-block: 1px solid var(--line); }
.csv-rows li { padding-block: 7px; }
.csv-rows li + li { border-top: 1px solid var(--line); }
.csv-row-main { display: grid; grid-template-columns: minmax(0,1fr) auto; align-items: center; gap: 8px; }
.csv-row-main small { display: block; color: var(--muted); font-weight: 500; }
.csv-row-main .csv-row-warning { color: #805416; }
.csv-row-label, .csv-check { min-height: 44px; align-content: center; }
.csv-check { display: flex; align-items: center; gap: 9px; }
.csv-check input { width: 18px; height: 18px; min-height: 0; margin: 0; flex: none; accent-color: var(--olive); }
.csv-check:has(input:enabled) { cursor: pointer; }
.csv-amount { max-width: 38vw; color: var(--ink); font-size: .91rem; font-variant-numeric: tabular-nums; }
.csv-row-details { padding-inline-start: 27px; }
.csv-row-details p:empty { display: none; }
.csv-row-details .quiet, .csv-refresh { justify-self: start; padding-inline: 0; }
.csv-footer { display: flex; flex-wrap: wrap; justify-content: stretch; gap: 8px; }
.csv-footer button { flex: 1; }
</style>
