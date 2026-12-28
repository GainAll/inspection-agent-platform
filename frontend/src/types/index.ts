export interface TopProcess {
  pid: number
  name: string
  cpuPercent: number
  memoryMb: number
  memoryPercent: number
  state: string
}

export interface HostSnapshot {
  hostName: string
  osInfo: string
  cpuModel: string
  logicalCores: number
  physicalCores: number
  cpuUsagePercent: number
  loadAvg1m: number
  memoryUsedGb: number
  memoryTotalGb: number
  memoryUsagePercent: number
  diskUsedGb: number
  diskTotalGb: number
  diskFreeGb: number
  diskUsagePercent: number
  uptimeFormatted: string
  uptimeSeconds: number
  processCount: number
  activeIp: string
  netRxKbps: number
  netTxKbps: number
  topProcesses: TopProcess[]
  collectedAt: string
}

export interface ReportFinding {
  skillKey: string
  dimension: string
  level: 'CRITICAL' | 'ATTENTION' | 'HEALTHY' | 'ERROR'
  statusBadge: string
  primaryValue: string
  percent?: number | null
  plainVerdict: string
  thresholdHint?: string
  priority: number
}

export interface ReportRecommendation {
  priority: 'HIGH' | 'MEDIUM' | 'LOW'
  title: string
  action: string
  reason: string
}

export interface AgentStepEvent {
  stepId: string
  type: 'PLAN' | 'SKILL_START' | 'SKILL_DONE' | 'SYNTHESIS_START' | 'SYNTHESIS_DONE' | 'ERROR'
  title: string
  skillKey?: string
  skillName?: string
  status: 'running' | 'success' | 'warning' | 'error'
  summary: string
  command?: string
  durationMs?: number
  detail?: Record<string, any>
}

export interface ChatSessionItem {
  sessionId: string
  title: string
  updatedAt: string
  messageCount: number
  latestReportId?: number | null
}

export interface AuditLogEntry {
  timestamp: string
  level: 'INFO' | 'OK' | 'WARN' | 'ERROR'
  source: string
  reportId?: number
  command?: string
  durationMs?: number
  message: string
}

export interface HarnessMetrics {
  recentLlmCalls: number
  totalTokens: number
  promptTokens: number
  completionTokens: number
  avgLlmLatencyMs: number
  recentToolCalls: number
  toolSuccessCount: number
  securityBlockedCount: number
  toolFailCount: number
  toolSuccessRate: number
  avgToolLatencyMs: number
}

export interface ScheduledTaskItem {
  id?: number
  name: string
  cronExpr: string
  modelId?: number | null
  webhookUrl?: string
  enabled: boolean
  maxRetries?: number
  lastStatus?: string
  lastHealthLevel?: string
  lastReportId?: number
  lastSummary?: string
  alertCount?: number
  runCount?: number
  lastRunAt?: string
}

export interface InspectionReport {
  id: number
  title: string
  hostName: string
  osInfo: string
  triggerType: string
  modelUsed: string
  healthScore: number
  healthLevel: 'HEALTHY' | 'ATTENTION' | 'CRITICAL'
  tldrSummary: string
  findingsJson: string
  recommendationsJson: string
  rawMetricsJson: string
  executionStepsJson: string
  markdownContent: string
  durationMs: number
  createdAt: string
}

export interface ReportComparison {
  hasPrevious: boolean
  summary: string
  previousReportId?: number
  previousCreatedAt?: string
  previousHealthScore?: number
  scoreDelta?: number
  metricDiffs?: Array<{
    label: string
    unit: string
    current: number
    previous: number
    delta: number
  }>
}

export interface SkillDefinition {
  id?: number
  skillKey: string
  name: string
  category: string
  description: string
  executionType: 'BUILTIN_OSHI' | 'LOCAL_FILE' | 'LOG_ANALYZE' | 'RAG_SOP' | 'READONLY_SHELL' | 'HTTP_GET'
  configJson: string
  inputSchemaJson?: string
  promptHint?: string
  riskLevel?: string
  timeoutMs?: number
  enabled: boolean
  builtin?: boolean
  sortOrder?: number
}

export interface SkillExecutionResult {
  skillKey: string
  skillName: string
  category: string
  success: boolean
  level: string
  headline: string
  plainSummary: string
  primaryPercent?: number
  primaryValueText?: string
  thresholdHint?: string
  durationMs: number
  rawData?: Record<string, any>
  errorMessage?: string
}

export interface LlmModel {
  id?: number
  name: string
  provider: 'BUILTIN_RULE' | 'OLLAMA' | 'DEEPSEEK' | 'QWEN' | 'OPENAI_COMPAT'
  baseUrl: string
  apiKey: string
  modelName: string
  temperature: number
  maxTokens: number
  timeoutSeconds?: number
  enabled: boolean
  isDefault: boolean
  description?: string
}

export interface AgentPreset {
  id: string
  label: string
  badge: string
  description: string
  prompt: string
  triggerType: string
}

export interface ChatItem {
  id: string
  role: 'user' | 'assistant'
  content: string
  steps?: AgentStepEvent[]
  report?: InspectionReport | null
  reportId?: number | null
  modelUsed?: string
  loading?: boolean
  createdAt?: string
}

export interface DashboardOverview {
  snapshot: HostSnapshot
  totalSkills: number
  enabledSkills: number
  totalModels: number
  defaultModel: { id: number; name: string; provider: string } | null
  latestReport: InspectionReport | null
  recentReportsCount: number
}
