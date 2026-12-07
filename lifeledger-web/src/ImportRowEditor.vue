<script setup lang="ts">
import { computed, ref } from 'vue'
import type { Account, Category, LedgerRecord } from './api'
import { typeNames } from './statementImport'
import type { ImportFields, ImportRow } from './statementImport'

const props = defineProps<{ row: ImportRow; initial: ImportFields; accounts: Account[]; categories: Category[];
  records: LedgerRecord[]; amountsHidden?: boolean }>()
const emit = defineEmits<{ save: [fields: ImportFields]; cancel: [] }>()

const type = ref(props.initial.type ?? '')
const occurredAt = ref(props.initial.occurredAt ?? '')
const amount = ref(props.initial.amount ?? '')
const note = ref(props.initial.note ?? '')
const account = ref(props.initial.accountId ?? '')
const category = ref(props.initial.categoryId ?? '')
const destination = ref(props.initial.toAccountId ?? '')
const original = ref(props.initial.originalRecordId ?? '')
const matchingCategories = computed(() => props.categories.filter(item => item.type === type.value))
const destinations = computed(() => props.accounts.filter(item => item.id !== account.value))
const expenses = computed(() => props.records.filter(record => record.type === 'EXPENSE'))

function save() {
  const fields = { type: type.value, occurredAt: occurredAt.value, amount: amount.value, note: note.value }
  if (type.value === 'REFUND') {
    emit('save', { ...fields, originalRecordId: original.value })
  } else if (type.value === 'TRANSFER') {
    emit('save', { ...fields, accountId: account.value, toAccountId: destination.value })
  } else {
    emit('save', { ...fields, accountId: account.value, categoryId: category.value })
  }
}
</script>

<template>
  <form class="import-row-form" @submit.prevent="save">
    <h3>修正第 {{ row.lineNumber }} 行</h3>
    <div class="import-field-grid">
      <label>交易类型
        <select v-model="type" required @change="category = ''">
          <option value="" disabled>请选择类型</option>
          <option v-for="(name, value) in typeNames" :key="value" :value="value">{{ name }}</option>
        </select>
      </label>
      <label>金额<input v-model.trim="amount" inputmode="decimal" pattern="[0-9]{1,16}([.][0-9]{1,2})?" required /></label>
      <label class="import-wide">发生时间
        <input v-model.trim="occurredAt" required placeholder="2026-12-04T12:00:00+08:00" />
      </label>
      <template v-if="type === 'REFUND'">
        <label class="import-wide">原支出
          <select v-model="original" required>
            <option value="" disabled>请选择原支出</option>
            <option v-for="expense in expenses" :key="expense.id" :value="expense.id">
              #{{ expense.id }} · {{ amountsHidden ? '••••' : '¥' + expense.amount }} {{ expense.note }}
            </option>
          </select>
        </label>
      </template>
      <template v-else-if="type">
        <label>{{ type === 'TRANSFER' ? '转出账户' : '账户' }}
          <select v-model="account" required @change="account === destination && (destination = '')">
            <option value="" disabled>请选择账户</option>
            <option v-for="item in accounts" :key="item.id" :value="item.id">{{ item.name }}</option>
          </select>
        </label>
        <label v-if="type === 'TRANSFER'">转入账户
          <select v-model="destination" required>
            <option value="" disabled>请选择转入账户</option>
            <option v-for="item in destinations" :key="item.id" :value="item.id">{{ item.name }}</option>
          </select>
        </label>
        <label v-else>分类
          <select v-model="category" required>
            <option value="" disabled>请选择分类</option>
            <option v-for="item in matchingCategories" :key="item.id" :value="item.id">{{ item.name }}</option>
          </select>
        </label>
      </template>
      <label class="import-wide">备注<textarea v-model="note" rows="2" maxlength="200"></textarea></label>
    </div>
    <div class="import-actions">
      <button class="primary">保存修正</button>
      <button class="quiet" type="button" @click="emit('cancel')">取消修正</button>
    </div>
  </form>
</template>
