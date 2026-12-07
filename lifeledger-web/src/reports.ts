import type { Category } from './api'

export interface Budget {
  id: string
  month: string
  categoryId: string | null
  limit: string
  spent: string
}

interface MonthlyTotals {
  month: string
  income: string
  netExpense: string
}

interface MonthSummary extends MonthlyTotals {
  currency: 'CNY'
  updatedAt: string | null
}

export interface Overview extends MonthSummary {
  budgets: Budget[]
}

export interface Statistics extends MonthSummary {
  categories: { categoryId: string; netExpense: string }[]
  trend: MonthlyTotals[]
}

export interface BudgetNotification {
  id: string
  ledgerId: string
  budgetId: string
  month: string
  categoryId: string | null
  threshold: 80 | 100
  spent: string
  limit: string
  createdAt: string
  readAt: string | null
}

export function currentMonth(timeZone: string) {
  const formatter = new Intl.DateTimeFormat('sv-SE', { timeZone, year: 'numeric', month: '2-digit' })
  return formatter.format(new Date())
}

export function categoryLabel(id: string, categories: Category[]) {
  return categories.find(category => category.id === id)?.name ?? `分类 ${id}`
}

export function money(value: string) {
  const [units, cents = ''] = value.split('.')
  const grouped = units.replace(/\B(?=(\d{3})+(?!\d))/g, ',')
  return `¥${grouped}.${cents.padEnd(2, '0')}`
}

export function amountInCents(value: string) {
  const [units, cents = ''] = value.split('.')
  return BigInt(units + cents.padEnd(2, '0'))
}

export function moneyFromCents(value: bigint) {
  const absolute = value < 0n ? -value : value
  const cents = (absolute % 100n).toString().padStart(2, '0')
  return money(`${value < 0n ? '-' : ''}${absolute / 100n}.${cents}`)
}

export function displayTime(value: string, timeZone: string) {
  return new Intl.DateTimeFormat('zh-CN', {
    timeZone, month: '2-digit', day: '2-digit', hour: '2-digit', minute: '2-digit',
    hourCycle: 'h23',
  }).format(new Date(value))
}
