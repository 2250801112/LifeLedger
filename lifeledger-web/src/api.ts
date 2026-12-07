export type CategoryType = 'EXPENSE' | 'INCOME'
export type RecordType = CategoryType | 'TRANSFER' | 'REFUND'

export interface Ledger {
  id: string
  name: string
  currency: 'CNY'
  timeZone: string
}

export interface Account {
  id: string
  ledgerId: string
  name: string
}

export interface Category extends Account {
  type: CategoryType
}

type StandardRecordFields = { accountId: string; originalRecordId?: never } & (
  | { type: CategoryType; categoryId: string; toAccountId?: never }
  | { type: 'TRANSFER'; toAccountId: string; categoryId?: never }
)

interface CommonRecordFields {
  amount: string
  occurredAt: string
  note: string
}

type RefundFields = { type: 'REFUND'; originalRecordId: string }
export type RecordFields = CommonRecordFields & (StandardRecordFields | RefundFields)

export type LedgerRecord = CommonRecordFields & (StandardRecordFields
  | (RefundFields & { accountId: string; categoryId: string; toAccountId?: never })) & {
  id: string
  ledgerId: string
  version: number
}

interface Session {
  accessToken: string
  expiresIn: number
}

interface RequestOptions {
  method?: 'GET' | 'POST' | 'PUT' | 'PATCH' | 'DELETE'
  body?: object
  key?: string
  signal?: AbortSignal
  authenticated?: boolean
}

export class ApiError extends Error {
  constructor(readonly status: number, readonly code: string) {
    super(code)
  }
}

async function request<T>(path: string, options: RequestOptions = {}): Promise<T> {
  const headers = new Headers()
  if (options.authenticated) headers.set('Authorization', `Bearer ${await accessToken()}`)
  const body = options.body
  if (body && !(body instanceof FormData)) headers.set('Content-Type', 'application/json')
  if (options.key) headers.set('Idempotency-Key', options.key)
  const response = await fetch(`/api/v1${path}`, {
    method: options.method,
    headers,
    body: body instanceof FormData ? body : body && JSON.stringify(body),
    signal: options.signal,
  })
  if (!response.ok) {
    const contentType = response.headers.get('Content-Type') ?? ''
    const failure = contentType.includes('application/json') ? await response.json() as { code: string } : null
    throw new ApiError(response.status, failure?.code ?? '')
  }
  return response.status === 204 ? undefined as T : response.json()
}

let session: (Session & { expiresAt: number }) | undefined
let refreshing: Promise<void> | undefined

function accept(credentials: Session) {
  session = { ...credentials, expiresAt: Date.now() + credentials.expiresIn * 1000 }
}

function refresh() {
  if (!refreshing) {
    refreshing = request<Session>('/auth/refresh', { method: 'POST', body: {} })
      .then(accept)
      .finally(() => { refreshing = undefined })
  }
  return refreshing
}

async function accessToken() {
  if (!session || session.expiresAt <= Date.now() + 30_000) await refresh()
  return session!.accessToken
}

export async function restoreSession() {
  try {
    await refresh()
    return true
  } catch (error) {
    if (error instanceof ApiError && error.status === 401) return false
    throw error
  }
}

export async function signIn(username: string, password: string, register: boolean) {
  const body = { username, password }
  if (register) await request('/auth/register', { method: 'POST', body })
  accept(await request<Session>('/auth/login', { method: 'POST', body }))
}

export function api<T>(path: string, options: Omit<RequestOptions, 'authenticated'> = {}) {
  return request<T>(path, { ...options, authenticated: true })
}

const messages: Record<string, string> = {
  PROJECTION_INITIALIZING: '流水正在同步，请稍后再保存预算。',
  USERNAME_TAKEN: '这个用户名已被注册。',
  UNAUTHENTICATED: '登录已失效，请重新登录。',
  INVALID_CSV: '请选择非空的 CSV 文件。',
  PAYLOAD_TOO_LARGE: 'CSV 文件不能超过 10 MiB。',
  INVALID_IMPORT_SELECTION: '选中的行已不可用，请刷新任务后再提交。',
  PREVIEW_NOT_READY: '账单还未解析完成。',
  IMPORT_ALREADY_CONFIRMED: '此任务已经确认，请刷新查看结果。',
  IMPORT_IN_PROGRESS: '任务正在入账，请稍后刷新。',
  IMPORT_NOT_RETRYABLE: '当前任务没有可重试的行。',
  INVALID_REQUEST: '请检查输入内容。',
  NOT_FOUND: '这条记录或账本已不可用。',
  IDEMPOTENCY_CONFLICT: '此提交编号已用于其他内容。',
  REFUND_LIMIT_EXCEEDED: '累计退款不能超过原支出金额，请调整本次金额。',
  EXPENSE_HAS_REFUNDS: '这笔支出已有退款。可以修改备注，删除或改动其他字段前须先删除关联退款。',
  BUDGET_EXISTS: '这个月份和范围已有预算，请刷新后编辑。',
  INVALID_CATEGORY: '请选择当前账本的支出分类。',
  VERSION_CONFLICT: '这笔流水已在别处更新。请返回列表刷新后再编辑。',
  DEPENDENCY_UNAVAILABLE: '服务暂时不可用。请稍后重试。',
}

export function describeError(error: unknown) {
  if (error instanceof ApiError) {
    return messages[error.code] ?? (error.status >= 500 ? messages.DEPENDENCY_UNAVAILABLE : '请求失败，请检查后重试。')
  }
  return '无法连接服务，请检查网络后重试。'
}
