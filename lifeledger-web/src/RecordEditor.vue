<script setup lang="ts">
import { computed, nextTick, onMounted, ref } from 'vue'
import AppIcon from './AppIcon.vue'
import type { Account, Category, LedgerRecord, RecordFields, RecordType } from './api'

const props = defineProps<{
  accounts: Account[]
  categories: Category[]
  record?: LedgerRecord
  refundFor?: LedgerRecord
  amountsHidden?: boolean
  expenseProtected: boolean
  busy: boolean
  error: string
  conflict: boolean
}>()
const emit = defineEmits<{
  submit: [fields: RecordFields]
  close: []
  remove: []
  refund: [original: LedgerRecord]
}>()

// The MVP's ledger time zone is Asia/Shanghai. Keep the original precision when a timestamp is not edited.
function shanghaiInput(value: string) {
  const parts = new Intl.DateTimeFormat('sv-SE', {
    timeZone: 'Asia/Shanghai', dateStyle: 'short', timeStyle: 'medium',
  }).format(new Date(value))
  return parts.replace(' ', 'T')
}

const originalTime = shanghaiInput(props.record?.occurredAt ?? new Date().toISOString())
const originalRecordId = props.refundFor?.id ?? props.record?.originalRecordId
type StandardKind = Exclude<RecordType, 'REFUND'>

function defaultKind(): StandardKind {
  if (props.record && props.record.type !== 'REFUND') return props.record.type
  if (props.categories.some(category => category.type === 'EXPENSE')) return 'EXPENSE'
  return props.categories.length ? 'INCOME' : 'TRANSFER'
}

const initialKind = defaultKind()
const kind = ref(initialKind)
const isRefund = originalRecordId != null
const availableCategories = computed(() => props.categories.filter(category => category.type === kind.value))
const onlyCategoryId = computed(() => availableCategories.value.length === 1 ? availableCategories.value[0].id : '')
const onlyAccountId = props.accounts.length === 1 ? props.accounts[0].id : ''
const initialAccountId = isRefund ? '' : props.record?.accountId ?? onlyAccountId
const initialCategoryId = props.record ? props.record.categoryId ?? '' : onlyCategoryId.value
const date = ref(originalTime)
const amount = ref(props.record?.amount ?? '')
const amountDisplay = ref<HTMLElement>()
const amountKeys = ['1', '2', '3', '4', '5', '6', '7', '8', '9', '.', '0', 'backspace']
const canSaveAmount = computed(() => /^[0-9]{1,16}(\.[0-9]{1,2})?$/.test(amount.value) && /[1-9]/.test(amount.value))
const accountId = ref(initialAccountId)
const categoryId = ref(initialCategoryId)
const toAccountId = ref(props.record?.toAccountId ?? '')
const isTransfer = computed(() => kind.value === 'TRANSFER')
const canTransfer = computed(() => props.accounts.length >= 2)
const receivingAccounts = computed(() => props.accounts.filter(account => account.id !== accountId.value))
const note = ref(props.record?.note ?? '')
const hasChanges = computed(() => (!isRefund && kind.value !== initialKind)
  || date.value !== originalTime
  || amount.value !== (props.record?.amount ?? '')
  || accountId.value !== initialAccountId
  || categoryId.value !== initialCategoryId
  || toAccountId.value !== (props.record?.toAccountId ?? '')
  || note.value !== (props.record?.note ?? ''))
const sheet = ref<HTMLDialogElement>()
type ExitAction = 'close' | 'refund'
const pendingExit = ref<ExitAction>()
const continueEditing = ref<HTMLButtonElement>()
let previousFocus: HTMLElement | null = null
onMounted(() => sheet.value!.showModal())

function leave(action: ExitAction) {
  if (action === 'refund') emit('refund', props.record!)
  else emit('close')
}

async function requestExit(action: ExitAction) {
  if (props.busy) return
  if (!hasChanges.value) {
    leave(action)
    return
  }
  previousFocus = document.activeElement as HTMLElement | null
  pendingExit.value = action
  await nextTick()
  continueEditing.value!.focus()
}

async function keepEditing() {
  pendingExit.value = undefined
  await nextTick()
  previousFocus?.focus()
}

function cancelDialog() {
  if (pendingExit.value) void keepEditing()
  else void requestExit('close')
}

function clickBackdrop(event: MouseEvent) {
  const { left, right, top, bottom } = sheet.value!.getBoundingClientRect()
  if (event.clientX < left || event.clientX > right || event.clientY < top || event.clientY > bottom) {
    cancelDialog()
  }
}

function selectKind(value: StandardKind) {
  if (kind.value !== value) {
    kind.value = value
    categoryId.value = onlyCategoryId.value
    toAccountId.value = ''
  }
}

function updateAmount(value: string) {
  const next = value.startsWith('.') ? `0${value}` : value
  if (next === amount.value || !/^[0-9]{0,16}(\.[0-9]{0,2})?$/.test(next)) return
  amount.value = next
  const display = amountDisplay.value!
  display.classList.remove('bump')
  void display.offsetWidth
  display.classList.add('bump')
}

function typeAmount(event: Event) {
  const input = event.target as HTMLInputElement
  updateAmount(input.value.trim())
  if (input.value !== amount.value) input.value = amount.value
}

function pressAmountKey(key: string) {
  if (key === 'backspace') updateAmount(amount.value.slice(0, -1))
  else if (key === '.') updateAmount(`${amount.value}.`)
  else updateAmount(amount.value === '0' ? key : `${amount.value}${key}`)
}

function submit() {
  const occurredAt = props.record && date.value === originalTime
    ? props.record.occurredAt
    : `${date.value.length === 16 ? date.value + ':00' : date.value}+08:00`
  const fields = { amount: amount.value, occurredAt, note: note.value }
  if (originalRecordId != null) {
    emit('submit', { ...fields, type: 'REFUND', originalRecordId })
  } else if (kind.value === 'TRANSFER') {
    emit('submit', { ...fields, type: kind.value, accountId: accountId.value, toAccountId: toAccountId.value })
  } else {
    emit('submit', { ...fields, type: kind.value, accountId: accountId.value, categoryId: categoryId.value })
  }
}
</script>

<template>
  <dialog ref="sheet" class="record-sheet" :aria-labelledby="pendingExit ? 'discard-title' : 'editor-title'"
    @cancel.prevent="cancelDialog" @click.self="clickBackdrop">
    <div class="sheet-handle" aria-hidden="true"></div>
    <div v-if="pendingExit" class="discard-confirmation">
      <h2 id="discard-title">放弃未保存的修改？</h2>
      <div class="finance-actions">
        <button ref="continueEditing" class="primary" type="button" @click="keepEditing">继续编辑</button>
        <button class="danger quiet" type="button" @click="leave(pendingExit)">放弃修改</button>
      </div>
    </div>
    <header v-show="!pendingExit" class="sheet-header">
      <h2 id="editor-title">{{ record ? '编辑流水' : isRefund ? '登记退款' : '记一笔' }}</h2>
      <button class="quiet close-sheet" type="button" aria-label="关闭" autofocus :disabled="busy" @click="requestExit('close')">
        <AppIcon name="close" />
      </button>
    </header>
    <form v-show="!pendingExit" class="editor-form" @submit.prevent="submit">
      <fieldset class="editor-fields" :disabled="busy || conflict">
        <legend class="sr-only">流水信息</legend>
        <p v-if="isRefund" class="muted">
          关联支出 #{{ originalRecordId }}<template v-if="refundFor"> · {{ amountsHidden ? '••••' : '¥' + refundFor.amount }}</template>
        </p>
        <p v-if="expenseProtected" class="muted">此支出已有退款，只能修改备注。</p>
        <div v-if="!isRefund" class="segmented" role="group" aria-label="收支类型">
          <button type="button" :aria-pressed="kind === 'EXPENSE'" :disabled="expenseProtected" @click="selectKind('EXPENSE')">支出</button>
          <button type="button" :aria-pressed="kind === 'INCOME'" :disabled="expenseProtected" @click="selectKind('INCOME')">收入</button>
          <button type="button" :aria-pressed="isTransfer" :disabled="!canTransfer || expenseProtected" @click="selectKind('TRANSFER')">转账</button>
        </div>
        <label class="editor-amount">
          <span ref="amountDisplay" class="amount-display" :class="{ 'long-amount': amount.length > 12 }">
            <span aria-hidden="true">¥</span>
            <input :value="amount" aria-label="金额" :disabled="expenseProtected" :inputmode="record ? 'decimal' : 'none'"
              pattern="[0-9]{1,16}([.][0-9]{1,2})?" placeholder="0.00" required @input="typeAmount" />
          </span>
        </label>

        <fieldset v-if="!isRefund && !isTransfer && availableCategories.length" class="category-field" :disabled="expenseProtected">
          <legend class="sr-only">分类</legend>
          <div class="category-tiles">
            <label v-for="category in availableCategories" :key="category.id" class="category-tile">
              <input v-model="categoryId" type="radio" name="record-category" :value="category.id" required />
              <span class="category-label">
                <AppIcon :name="category.type === 'EXPENSE' ? 'expense' : 'income'"
                  :category="category.type === 'EXPENSE' ? category.name : undefined" />
                <span>{{ category.name }}</span>
              </span>
            </label>
          </div>
        </fieldset>

        <div class="record-meta" :class="{ 'transfer-meta': !isRefund && isTransfer }">
          <label v-if="!isRefund" class="account-field">
            <span v-if="isTransfer">转出账户</span>
            <select v-model="accountId" :aria-label="isTransfer ? '转出账户' : '账户'" :disabled="expenseProtected" required
              @change="accountId === toAccountId && (toAccountId = '')">
              <option value="" disabled>选择账户</option>
              <option v-for="account in accounts" :key="account.id" :value="account.id">{{ account.name }}</option>
            </select>
          </label>
          <label v-if="!isRefund && isTransfer">转入账户
            <select v-model="toAccountId" aria-label="转入账户" required>
              <option value="" disabled>选择转入账户</option>
              <option v-for="account in receivingAccounts" :key="account.id" :value="account.id">{{ account.name }}</option>
            </select>
          </label>
          <label class="date-field">
            <span class="sr-only">发生时间（北京时间）</span>
            <input v-model="date" :disabled="expenseProtected" type="datetime-local" step="1" required />
          </label>
          <label class="note-field">
            <span class="sr-only">备注</span>
            <input v-model="note" maxlength="200" placeholder="添加备注" />
          </label>
        </div>

        <div v-if="!record" class="amount-keypad" role="group" aria-label="数字键盘">
          <button v-for="key in amountKeys" :key="key" type="button"
            :aria-label="key === 'backspace' ? '删除一位' : key === '.' ? '小数点' : undefined" @click="pressAmountKey(key)">
            <AppIcon v-if="key === 'backspace'" name="backspace" />
            <template v-else>{{ key }}</template>
          </button>
        </div>
      </fieldset>
      <p v-if="!isRefund && !isTransfer && !availableCategories.length" class="muted">请在「账户与分类」中添加对应的{{ kind === 'EXPENSE' ? '支出' : '收入' }}分类。</p>
      <p v-if="error" class="error" role="alert">{{ error }}</p>
      <button v-if="conflict" class="primary sheet-submit" type="button" @click="requestExit('close')">返回流水列表</button>
      <button v-else class="primary sheet-submit" type="submit"
        :disabled="busy || (!record && !canSaveAmount) || (!isRefund && !isTransfer && !availableCategories.length)">
        {{ busy ? '正在处理…' : record ? '保存修改' : '保存流水' }}
      </button>
      <button v-if="record?.type === 'EXPENSE' && !conflict" class="quiet" type="button" :disabled="busy"
        @click="requestExit('refund')">登记退款</button>
      <button v-if="record && !conflict && !expenseProtected" class="danger quiet" type="button" :disabled="busy"
        @click="emit('remove')">删除这笔流水</button>
    </form>
  </dialog>
</template>

<style scoped>
.record-sheet {
  position: fixed;
  inset: auto 0 0;
  width: min(100%, var(--app-width));
  max-width: none;
  max-height: calc(100dvh - 17px);
  margin: 0 auto;
  padding: 9px var(--page-gutter) max(15px, env(safe-area-inset-bottom));
  border: 0;
  border-radius: 26px 26px 0 0;
  background: var(--paper);
  overscroll-behavior: contain;
}

.record-sheet::backdrop { background: rgb(16 21 16 / 46%); }
.record-sheet-enter-active { transition: transform 300ms var(--ease-out); }
.record-sheet-leave-active { transition: transform 235ms cubic-bezier(.48, 0, .72, .45); }
.record-sheet-enter-active::backdrop { transition: opacity 220ms var(--ease-out); }
.record-sheet-leave-active::backdrop { transition: opacity 235ms ease; }
.record-sheet-enter-from, .record-sheet-leave-to { transform: translateY(100%); }
.record-sheet-enter-from::backdrop, .record-sheet-leave-to::backdrop { opacity: 0; }

.sheet-handle {
  width: 30px;
  height: 4px;
  margin: 0 auto 2px;
  border-radius: 4px;
  background: #c4c8b8;
}

.sheet-header { display: flex; align-items: center; justify-content: space-between; min-height: 49px; }
.sheet-header h2 { font-size: 21px; letter-spacing: -.04em; }
.close-sheet {
  display: grid;
  width: 44px;
  margin-inline-end: -7px;
  padding: 0;
  place-items: center;
  border-radius: 50%;
  color: var(--ink);
}
.close-sheet svg { width: 20px; height: 20px; }
.discard-confirmation { display: grid; gap: 16px; padding-block: 13px 3px; }

.editor-form, .editor-fields { display: grid; gap: 10px; }
.editor-fields { min-inline-size: 0; padding: 0; margin: 0; border: 0; }
.segmented {
  display: grid;
  grid-template-columns: repeat(3, minmax(0, 1fr));
  gap: 2px;
  padding: 2px;
  border-radius: 10px;
  background: #e6e8dd;
}
.segmented button {
  min-height: 41px;
  border: 0;
  border-radius: 8px;
  background: transparent;
  color: var(--ink);
  font-size: 13px;
  font-weight: 650;
}
.segmented button[aria-pressed='true'] {
  background: var(--black);
  color: var(--surface);
}

.amount-display {
  display: flex;
  align-items: baseline;
  gap: .12em;
  font-size: clamp(36px, 12vw, 53px);
  font-variant-numeric: tabular-nums;
  font-weight: 680;
  line-height: 1.15;
  letter-spacing: -.04em;
  transform-origin: left center;
}
.amount-display.long-amount { font-size: clamp(25px, 6vw, 36px); }
.amount-display.bump { animation: amount-bump 165ms var(--ease-out); }
@keyframes amount-bump { 48% { transform: scale(1.035); } }
.amount-display input {
  min-height: 0;
  padding: 0;
  border: 0;
  background: transparent;
  font: inherit;
  letter-spacing: inherit;
}
.amount-display input::placeholder { color: var(--ink); }

.category-field {
  min-inline-size: 0;
  padding: 0;
  margin: 0;
  border: 0;
}
.category-tiles { display: grid; grid-template-columns: repeat(4, minmax(0, 1fr)); gap: 5px; }
.category-tile { position: relative; font-size: 12px; }
.category-tile input {
  position: absolute;
  inset: 0;
  width: 100%;
  height: 100%;
  margin: 0;
  opacity: 0;
  cursor: pointer;
}
.category-field:disabled .category-tile input { cursor: default; }
.category-label {
  display: grid;
  min-height: 57px;
  padding: 5px 3px;
  place-items: center;
  align-content: center;
  gap: 4px;
  border-radius: 12px;
  color: var(--muted);
  text-align: center;
  overflow-wrap: anywhere;
}
.category-label svg { width: 19px; height: 19px; }
.category-tile input:enabled:hover + .category-label { background: #e9ebdf; }
.category-tile input:checked + .category-label {
  background: var(--lime-soft);
  color: var(--ink);
  font-weight: 700;
}
.category-tile input:focus-visible + .category-label {
  outline: 3px solid var(--focus);
  outline-offset: -3px;
}

.record-meta {
  display: flex;
  flex-wrap: wrap;
  gap: 4px 8px;
  align-items: end;
  color: var(--muted);
}
.record-meta > label { flex: 1 1 85px; font-size: 12px; }
.record-meta .account-field { flex: 0 1 76px; max-width: 33%; }
.record-meta .date-field { flex: 0 0 160px; }
.record-meta .note-field { flex: 1 1 64px; }
.record-meta :is(input, select) {
  min-height: 42px;
  padding: 4px;
  border: 1px solid transparent;
  border-radius: 6px;
  background: transparent;
  font-size: 12px;
}
.record-meta input::placeholder { color: var(--muted); }
.record-meta :is(input, select):hover:enabled { border-color: var(--line); }
.record-meta.transfer-meta > label { flex-basis: calc(50% - 4px); max-width: none; }

.amount-keypad {
  display: grid;
  grid-template-columns: repeat(3, minmax(0, 1fr));
  gap: 1px;
  overflow: hidden;
  border: 1px solid var(--line);
  border-radius: 13px;
  background: var(--line);
}
.amount-keypad button {
  display: grid;
  min-height: clamp(41px, 6.1dvh, 49px);
  padding: 0;
  place-items: center;
  border: 0;
  background: #f8f7f1;
  color: var(--ink);
  font-size: 23px;
  font-weight: 600;
  transition: background-color 170ms var(--ease-out), transform 170ms var(--ease-out);
}
.amount-keypad button svg { width: 23px; height: 23px; }
.amount-keypad button:focus-visible { outline-offset: -3px; }
.amount-keypad button:active:enabled { transform: scale(.965); background: var(--lime-soft); }

.sheet-submit {
  min-height: 49px;
  border-radius: 14px;
  background: var(--lime);
  color: var(--ink);
  font-size: 14px;
  transition: background-color 170ms var(--ease-out), transform 170ms var(--ease-out);
}
.sheet-submit:hover:enabled { background: #d1ed6d; }
.sheet-submit:active:enabled { transform: scale(.96); }

@media (prefers-reduced-motion: reduce) {
  .record-sheet-enter-active, .record-sheet-leave-active,
  .record-sheet-enter-active::backdrop, .record-sheet-leave-active::backdrop,
  .amount-keypad button, .sheet-submit { transition: none; }
  .amount-display.bump { animation: none; }
  .amount-keypad button:active:enabled, .sheet-submit:active:enabled { transform: none; }
}
</style>
