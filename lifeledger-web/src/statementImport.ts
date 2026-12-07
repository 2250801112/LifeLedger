import { api } from './api'
import type { RecordType } from './api'

export type ImportStatus = 'CREATED' | 'PARSING' | 'PREVIEW_READY' | 'IMPORTING' | 'SUCCEEDED' | 'PARTIAL_FAILED' | 'FAILED'
export type RowStatus = 'READY' | 'POSSIBLE_DUPLICATE' | 'INVALID' | 'PENDING' | 'IMPORTED' | 'FAILED' | 'SKIPPED'
export type ImportFields = Partial<Record<'occurredAt' | 'type' | 'amount' | 'accountId' | 'categoryId'
  | 'toAccountId' | 'originalRecordId' | 'note', string | null>>

export interface ImportTask {
  id: string
  ledgerId: string
  status: ImportStatus
  rowCount: number
  importedCount: number
  skippedCount: number
  failedCount: number
  errorCode?: string
}

export interface ImportRow {
  lineNumber: number
  status: RowStatus
  fields: ImportFields
  errorCode?: string | null
  recordId?: string | null
}

export const typeNames: Record<RecordType, string> = {
  EXPENSE: '支出',
  INCOME: '收入',
  TRANSFER: '转账',
  REFUND: '退款',
}

export const rowErrors: Record<string, string> = {
  INVALID_RECORD: '金额、时间或流水字段有误，请按所选类型填写。',
  INVALID_REQUEST: '账户、分类或原支出与当前账本不匹配。',
  COLUMN_COUNT_MISMATCH: '此行列数与表头不一致，请补齐字段。',
  REFUND_LIMIT_EXCEEDED: '累计退款超出原支出金额。',
}

export const fileErrors: Record<string, string> = {
  INVALID_CSV_HEADER: '表头缺少必填列、有重复列或包含未知字段。',
  INVALID_UTF8: '请将文件另存为 UTF-8 CSV。',
  MALFORMED_CSV: '无法读取 CSV，请检查双引号是否配对。',
  ROW_LIMIT_EXCEEDED: 'CSV 最多可包含 10,000 条数据。',
  CSV_NO_ROWS: 'CSV 没有可解析的数据行。',
  PARSE_DEPENDENCY_UNAVAILABLE: '服务读取文件失败，请重新上传。',
}

export function uploadStatement(ledgerId: string, file: File, signal: AbortSignal) {
  const body = new FormData()
  body.append('file', file)
  return api<ImportTask>(`/ledgers/${ledgerId}/imports`, { method: 'POST', body, signal })
}

export function fetchImport(id: string, signal: AbortSignal) {
  return api<ImportTask>(`/imports/${id}`, { signal })
}

export function fetchPreview(id: string, signal: AbortSignal) {
  return api<ImportRow[]>(`/imports/${id}/preview`, { signal })
}

export function submitImport(id: string, operation: 'confirm' | 'retry',
                             rows: { lineNumber: number; fields?: ImportFields }[], signal: AbortSignal) {
  return api<ImportTask>(`/imports/${id}/${operation}`, { method: 'POST', body: { rows }, signal })
}
