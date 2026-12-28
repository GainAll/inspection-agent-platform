import type {
  AgentPreset,
  AgentStepEvent,
  AuditLogEntry,
  ChatSessionItem,
  DashboardOverview,
  HarnessMetrics,
  HostSnapshot,
  InspectionReport,
  LlmModel,
  ReportComparison,
  ScheduledTaskItem,
  SkillDefinition,
  SkillExecutionResult
} from '../types'

async function request<T>(url: string, options?: RequestInit): Promise<T> {
  const res = await fetch(url, {
    headers: { 'Content-Type': 'application/json', ...(options?.headers || {}) },
    ...options
  })
  if (!res.ok) {
    let msg = `请求失败 (${res.status})`
    try {
      const data = await res.json()
      if (data?.error) msg = data.error
    } catch {}
    throw new Error(msg)
  }
  return res.json()
}

export const api = {
  getDashboardOverview: () => request<DashboardOverview>('/api/dashboard/overview'),
  getLiveSnapshot: () => request<HostSnapshot>('/api/dashboard/snapshot'),

  listSkills: () => request<SkillDefinition[]>('/api/skills'),
  getSkillWhitelist: () => request<{ allowedCommands: string[] }>('/api/skills/whitelist'),
  createSkill: (payload: SkillDefinition) =>
    request<SkillDefinition>('/api/skills', { method: 'POST', body: JSON.stringify(payload) }),
  updateSkill: (id: number, payload: Partial<SkillDefinition>) =>
    request<SkillDefinition>(`/api/skills/${id}`, { method: 'PUT', body: JSON.stringify(payload) }),
  toggleSkill: (id: number) =>
    request<SkillDefinition>(`/api/skills/${id}/toggle`, { method: 'PATCH' }),
  testSkill: (id: number) =>
    request<SkillExecutionResult>(`/api/skills/${id}/test`, { method: 'POST', body: '{}' }),
  deleteSkill: (id: number) =>
    request<{ deleted: boolean }>(`/api/skills/${id}`, { method: 'DELETE' }),

  listModels: () => request<LlmModel[]>('/api/models'),
  createModel: (payload: LlmModel) =>
    request<LlmModel>('/api/models', { method: 'POST', body: JSON.stringify(payload) }),
  updateModel: (id: number, payload: Partial<LlmModel>) =>
    request<LlmModel>(`/api/models/${id}`, { method: 'PUT', body: JSON.stringify(payload) }),
  setDefaultModel: (id: number) =>
    request<LlmModel>(`/api/models/${id}/default`, { method: 'POST' }),
  testModel: (id: number) =>
    request<{ ok: boolean; latencyMs: number; message: string }>(`/api/models/${id}/test`, { method: 'POST' }),
  syncOllamaModels: (setDefault = false) =>
    request<{ ok: boolean; discoveredCount: number; added: number; updated: number; message: string }>(
      '/api/models/ollama/sync',
      { method: 'POST', body: JSON.stringify({ setDefault }) }
    ),
  deleteModel: (id: number) =>
    request<{ deleted: boolean }>(`/api/models/${id}`, { method: 'DELETE' }),

  listReports: () => request<InspectionReport[]>('/api/reports'),
  getReport: (id: number) => request<InspectionReport>(`/api/reports/${id}`),
  compareReport: (id: number) => request<ReportComparison>(`/api/reports/${id}/compare`),
  deleteReport: (id: number) =>
    request<{ deleted: boolean }>(`/api/reports/${id}`, { method: 'DELETE' }),
  exportReportUrl: (id: number) => `/api/reports/${id}/export`,

  getAgentPresets: () => request<AgentPreset[]>('/api/agent/presets'),
  listChatSessions: () => request<ChatSessionItem[]>('/api/agent/sessions'),
  getChatHistory: (sessionId = 'default-session') =>
    request<any[]>(`/api/agent/history?sessionId=${encodeURIComponent(sessionId)}`),
  clearChatHistory: (sessionId = 'default-session') =>
    request<{ cleared: boolean }>(`/api/agent/history?sessionId=${encodeURIComponent(sessionId)}`, {
      method: 'DELETE'
    }),
  getAuditLogs: () => request<AuditLogEntry[]>('/api/logs'),
  getHarnessMetrics: () => request<HarnessMetrics>('/api/logs/metrics'),

  listScheduledTasks: () => request<ScheduledTaskItem[]>('/api/tasks'),
  createScheduledTask: (payload: ScheduledTaskItem) =>
    request<ScheduledTaskItem>('/api/tasks', { method: 'POST', body: JSON.stringify(payload) }),
  toggleScheduledTask: (id: number) =>
    request<ScheduledTaskItem>(`/api/tasks/${id}/toggle`, { method: 'PATCH' }),
  runScheduledTaskNow: (id: number) =>
    request<Record<string, any>>(`/api/tasks/${id}/run`, { method: 'POST' }),
  deleteScheduledTask: (id: number) =>
    request<{ deleted: boolean }>(`/api/tasks/${id}`, { method: 'DELETE' })
}

export interface StreamCallbacks {
  onRoute?: (info: { mode: 'CHAT' | 'QUERY_SKILL' | 'REPORT'; modelName: string }) => void
  onStep: (step: AgentStepEvent) => void
  onReply?: (payload: { mode: string; content: string; modelUsed?: string; steps?: AgentStepEvent[] }) => void
  onReport: (payload: { report: InspectionReport; steps: AgentStepEvent[] }) => void
  onDone: (info: { mode?: string; reportId?: number; durationMs: number }) => void
  onError: (message: string) => void
}

export async function streamAgentInspection(
  payload: { sessionId: string; message: string; modelId?: number | null; triggerType?: string; forceSkills?: string[] },
  callbacks: StreamCallbacks
) {
  const res = await fetch('/api/agent/chat/stream', {
    method: 'POST',
    headers: { 'Content-Type': 'application/json', Accept: 'text/event-stream' },
    body: JSON.stringify(payload)
  })
  if (!res.ok || !res.body) {
    callbacks.onError(`巡检连接失败 (${res.status})`)
    return
  }

  const reader = res.body.getReader()
  const decoder = new TextDecoder('utf-8')
  let buffer = ''

  while (true) {
    const { done, value } = await reader.read()
    if (done) break
    buffer += decoder.decode(value, { stream: true })

    const chunks = buffer.split('\n\n')
    buffer = chunks.pop() || ''

    for (const chunk of chunks) {
      const lines = chunk.split('\n')
      let eventName = 'message'
      const dataLines: string[] = []
      for (const line of lines) {
        if (line.startsWith('event:')) {
          eventName = line.slice(6).trim()
        } else if (line.startsWith('data:')) {
          dataLines.push(line.slice(5).trim())
        }
      }
      if (!dataLines.length) continue
      const raw = dataLines.join('\n')
      try {
        const parsed = JSON.parse(raw)
        if (eventName === 'route') callbacks.onRoute?.(parsed)
        else if (eventName === 'step') callbacks.onStep(parsed)
        else if (eventName === 'reply') callbacks.onReply?.(parsed)
        else if (eventName === 'report') callbacks.onReport(parsed)
        else if (eventName === 'done') callbacks.onDone(parsed)
        else if (eventName === 'error') callbacks.onError(parsed.message || '执行出错')
      } catch {
        // Ignore malformed partial frame
      }
    }
  }
}
