<template>
  <section class="rightpanel no-print">
    <!-- 顶部栏：支持放大/还原、新建会话、清空、关闭 -->
    <div class="rp-head">
      <div class="rp-title">
        <Bot :size="15" class="teal-ic" />
        <span>巡检助手</span>
      </div>
      <span v-if="isStreaming" class="run-pill">思考中…</span>

      <div class="rp-head-actions">
        <button
          type="button"
          class="rp-ic-btn"
          :title="expanded ? '还原宽度' : '放大对话窗'"
          @click="$emit('toggle-expand')"
        >
          <Minimize2 v-if="expanded" :size="14" />
          <Maximize2 v-else :size="14" />
        </button>
        <button type="button" class="rp-ic-btn" title="新建会话" @click="$emit('new-session')">
          <Plus :size="15" />
        </button>
        <button type="button" class="rp-ic-btn" title="清空当前对话" @click="clearCurrentChat">
          <Trash2 :size="14" />
        </button>
        <button type="button" class="rp-ic-btn" title="收起助手" @click="$emit('close')">
          <X :size="15" />
        </button>
      </div>
    </div>

    <!-- 自由对话流 -->
    <div ref="chatScrollRef" class="chat-scroll">
      <div v-if="!messages.length" class="empty-welcome">
        <div class="big-logo"><Bot :size="24" /></div>
        <h2>本机智能巡检助手</h2>
        <p>支持自由对话、本机巡检（CPU/内存/磁盘/报告），以及浏览、读取、搜索和保存本地文件。</p>
      </div>

      <div v-for="msg in messages" :key="msg.id" class="msg-row" :class="msg.role === 'user' ? 'is-me' : 'is-ai'">
        <div class="msg-av">
          <User v-if="msg.role === 'user'" :size="13" />
          <Bot v-else :size="14" />
        </div>

        <div class="msg-body">
          <div v-if="msg.role === 'user'" class="user-text">{{ msg.content }}</div>

          <template v-else>
            <!-- 思考中占位（纯聊天等待模型首字时） -->
            <div v-if="msg.loading && (!msg.steps || !msg.steps.length) && !msg.content" class="thinking-inline">
              <Loader2 :size="13" class="spin teal-ic" />
              <span>正在回复…</span>
            </div>

            <!-- 仅在调用了 Skill 时才显示思考规划与执行步骤（执行中自动展开，完成后自动收起） -->
            <div v-if="msg.steps && msg.steps.length" class="steps-drawer">
              <button
                type="button"
                class="steps-toggle"
                :class="{
                  'is-open': isStepsOpen(msg),
                  'is-running': msg.loading,
                  'has-fail': !msg.loading && failStepCount(msg.steps) > 0
                }"
                @click="toggleStepsDrawer(msg)"
              >
                <Loader2 v-if="msg.loading" :size="12" class="spin teal-ic" />
                <XCircle v-else-if="failStepCount(msg.steps) > 0" :size="12" class="fail-ic" />
                <CheckCircle2 v-else :size="12" class="pass-ic" />

                <span class="steps-toggle-text">
                  <template v-if="msg.loading">
                    执行中（已完成 {{ doneStepCount(msg.steps) }} / {{ msg.steps.length }} 步）
                  </template>
                  <template v-else>
                    已执行 {{ msg.steps.length }} 步（{{ passStepCount(msg.steps) }} 通过 / {{ failStepCount(msg.steps) }} 不通过）· {{ isStepsOpen(msg) ? '收起详情' : '展开详情' }}
                  </template>
                </span>

                <ChevronDown :size="13" class="steps-chevron" :class="{ open: isStepsOpen(msg) }" />
              </button>

              <div v-if="isStepsOpen(msg)" class="steps-body">
                <div v-if="deepThink && getThinkText(msg)" class="think-line">
                  <Brain :size="12" class="violet-ic" />
                  <span>{{ getThinkText(msg) }}</span>
                </div>

                <div class="step-list">
                  <div
                    v-for="st in msg.steps"
                    :key="st.stepId"
                    class="step-row"
                    :class="stepRowClass(st.status)"
                    @click="toggleStepExpand(msg.id + ':' + st.stepId)"
                  >
                    <div class="step-top">
                      <Loader2 v-if="st.status === 'running'" :size="12" class="spin muted-ic" />
                      <CheckCircle2 v-else-if="st.status === 'success'" :size="12" class="pass-ic" />
                      <XCircle v-else :size="12" class="fail-ic" />

                      <span class="step-pill" :class="stepRowClass(st.status)">
                        {{ st.status === 'running' ? '执行中' : st.status === 'success' ? '通过' : '不通过' }}
                      </span>
                      <span class="step-title">{{ st.title }}</span>
                      <span class="step-res" :title="st.summary">{{ st.summary }}</span>
                      <span v-if="st.durationMs != null" class="step-ms mono">{{ st.durationMs }}ms</span>
                    </div>

                    <div v-if="expandedSteps[msg.id + ':' + st.stepId]" class="step-expand">
                      <div v-if="st.command" class="step-cmd mono">$ {{ st.command }}</div>
                      <pre v-if="st.detail" class="step-raw mono">{{ JSON.stringify(st.detail, null, 2) }}</pre>
                    </div>
                  </div>
                </div>
              </div>
            </div>

            <!-- 仅在全面巡检（REPORT）时展示服务器指标表与下载 PDF 卡片 -->
            <div v-if="msg.report" class="report-card">
              <div class="rc-head">
                <span class="rc-status" :class="failedCount(msg.report) ? 'is-fail' : 'is-pass'">
                  <XCircle v-if="failedCount(msg.report)" :size="12" />
                  <CheckCircle2 v-else :size="12" />
                  <span>{{ failedCount(msg.report) ? `异常 ${failedCount(msg.report)} 项` : '正常' }}</span>
                </span>
                <p class="rc-tldr">{{ msg.report.tldrSummary }}</p>
              </div>

              <div class="mini-table-wrap">
                <table class="mini-table">
                  <thead>
                    <tr>
                      <th>服务器指标</th>
                      <th>采集值</th>
                      <th class="col-st">状态</th>
                    </tr>
                  </thead>
                  <tbody>
                    <tr
                      v-for="f in parseReportFindings(msg.report)"
                      :key="f.skillKey"
                      :class="'row-' + getFindingReportStatus(f).type"
                    >
                      <td>{{ f.dimension }}</td>
                      <td class="mono">{{ f.primaryValue }}</td>
                      <td class="col-st">
                        <span class="rep-pill" :class="'rep-' + getFindingReportStatus(f).type">
                          {{ getFindingReportStatus(f).label }}
                        </span>
                      </td>
                    </tr>
                  </tbody>
                </table>
              </div>

              <div class="rc-actions">
                <button
                  type="button"
                  class="btn btn-primary btn-sm"
                  :disabled="downloadingId === msg.report.id"
                  @click="handleDownloadPdf(msg.report)"
                >
                  <Loader2 v-if="downloadingId === msg.report.id" :size="12" class="spin" />
                  <Download v-else :size="12" />
                  <span>{{ downloadingId === msg.report.id ? '生成中…' : '下载 PDF' }}</span>
                </button>
                <button type="button" class="btn btn-sm" @click="$emit('view-report', msg.report.id)">
                  <FileText :size="12" /> 预览报告
                </button>
              </div>
            </div>

            <!-- 自由聊天 & 定向问答纯文本自然回复 -->
            <div v-else-if="msg.content" class="chat-answer">
              <p class="answer-text">{{ msg.content }}</p>
              <div class="answer-foot">
                <span v-if="msg.modelUsed" class="answer-model">{{ msg.modelUsed }}</span>
                <button
                  v-if="msg.reportId"
                  type="button"
                  class="link-btn"
                  @click="$emit('view-report', msg.reportId)"
                >
                  查看关联报告 #{{ msg.reportId }}
                </button>
              </div>
            </div>
          </template>
        </div>
      </div>
    </div>

    <!-- 底部输入区：轻量可选快捷指令 + 技能指定 + 模型切换 -->
    <div class="composer">
      <div class="quick-strip">
        <button
          v-for="p in presets"
          :key="p.id"
          type="button"
          class="q-chip"
          :disabled="isStreaming"
          @click="sendMessage(p.prompt, p.triggerType)"
        >
          {{ p.label }}
        </button>
      </div>

      <div class="composer-box">
        <textarea
          v-model="inputText"
          class="composer-input"
          rows="2"
          placeholder="自由提问、查 CPU/内存/磁盘，或读写本地文件（如：看看桌面有什么文件 / 读一下 start.sh）… (Enter 发送)"
          :disabled="isStreaming"
          @keydown="onKeydown"
        />

        <div class="composer-row">
          <div class="sk-dropdown-wrap">
            <button type="button" class="skbtn" @click.stop="skillMenuOpen = !skillMenuOpen">
              <Zap :size="12" class="teal-ic" />
              <span>{{ selectedSkillKey === 'AUTO' ? '自动匹配技能' : selectedSkillLabel }}</span>
              <ChevronDown :size="11" />
            </button>

            <div v-if="skillMenuOpen" class="skmenu" @click.stop>
              <button
                type="button"
                class="skopt"
                :class="{ active: selectedSkillKey === 'AUTO' }"
                @click="pickSkill('AUTO')"
              >
                <Sparkles :size="12" class="teal-ic" />
                <span>自动匹配技能</span>
              </button>
              <button
                v-for="sk in enabledSkills"
                :key="sk.skillKey"
                type="button"
                class="skopt"
                :class="{ active: selectedSkillKey === sk.skillKey }"
                @click="pickSkill(sk.skillKey)"
              >
                <Wrench :size="12" class="blue-ic" />
                <span>{{ sk.name }}</span>
              </button>
            </div>
          </div>

          <button
            type="button"
            class="ic-btn"
            :class="{ on: deepThink }"
            title="显示思考规划"
            @click="deepThink = !deepThink"
          >
            <Lightbulb :size="13" />
          </button>

          <select v-model="selectedModelId" class="model-sel" :disabled="isStreaming">
            <option v-for="m in enabledModels" :key="m.id" :value="m.id">
              {{ m.name }}
            </option>
          </select>

          <span class="spacer" />

          <button
            type="button"
            class="send-btn"
            :disabled="isStreaming || !inputText.trim()"
            @click="sendMessage(inputText, 'AGENT_CHAT')"
          >
            <Loader2 v-if="isStreaming" :size="14" class="spin" />
            <ArrowUp v-else :size="14" />
          </button>
        </div>
      </div>
    </div>
  </section>
</template>

<script setup lang="ts">
import { computed, nextTick, onMounted, onUnmounted, reactive, ref, watch } from 'vue'
import {
  ArrowUp,
  Bot,
  Brain,
  CheckCircle2,
  ChevronDown,
  Download,
  FileText,
  Lightbulb,
  Loader2,
  Maximize2,
  Minimize2,
  Plus,
  Sparkles,
  Trash2,
  User,
  Wrench,
  X,
  XCircle,
  Zap
} from 'lucide-vue-next'
import { api, streamAgentInspection } from '../api/client'
import type {
  AgentPreset,
  AgentStepEvent,
  ChatItem,
  InspectionReport,
  LlmModel,
  SkillDefinition
} from '../types'
import {
  exportReportToPdf,
  getFindingReportStatus,
  isFindingPassed,
  parseReportFindings
} from '../utils/reportDocBuilder'

const props = defineProps<{
  models: LlmModel[]
  skills: SkillDefinition[]
  sessionId: string
  selectedSkillKey: string
  expanded?: boolean
  pendingPrompt?: { text: string; triggerType?: string; ts: number } | null
}>()

const emit = defineEmits<{
  (e: 'close'): void
  (e: 'toggle-expand'): void
  (e: 'new-session'): void
  (e: 'update-skill-key', key: string): void
  (e: 'route-change', info: { mode: 'CHAT' | 'QUERY_SKILL' | 'REPORT'; modelName: string }): void
  (e: 'step-event', step: AgentStepEvent): void
  (e: 'reply-done'): void
  (e: 'report-created', report: InspectionReport): void
  (e: 'view-report', reportId: number): void
}>()

const chatScrollRef = ref<HTMLElement | null>(null)
const presets = ref<AgentPreset[]>([])
const messages = ref<ChatItem[]>([])
const inputText = ref('')
const isStreaming = ref(false)
const deepThink = ref(true)
const skillMenuOpen = ref(false)
const selectedModelId = ref<number | null>(null)
const downloadingId = ref<number | null>(null)
const expandedSteps = reactive<Record<string, boolean>>({})
const stepsOpenMap = reactive<Record<string, boolean>>({})

const enabledModels = computed(() => props.models.filter((m) => m.enabled))
const enabledSkills = computed(() => props.skills.filter((s) => s.enabled))

const selectedSkillLabel = computed(() => {
  if (props.selectedSkillKey === 'AUTO') return '自动匹配技能'
  const hit = props.skills.find((s) => s.skillKey === props.selectedSkillKey)
  return hit ? hit.name : props.selectedSkillKey
})

watch(
  () => props.models,
  (list) => {
    if (!list.length) return
    const exists = list.some((m) => m.id === selectedModelId.value && m.enabled)
    if (!exists) {
      const def = list.find((m) => m.isDefault && m.enabled) ?? list.find((m) => m.enabled)
      selectedModelId.value = def?.id ?? null
    }
  },
  { immediate: true }
)

watch(() => props.sessionId, () => loadHistory())

watch(
  () => props.pendingPrompt,
  (val) => {
    if (val?.text && !isStreaming.value) {
      sendMessage(val.text, val.triggerType || 'QUICK_CHECK')
    }
  }
)

function pickSkill(key: string) {
  emit('update-skill-key', key)
  skillMenuOpen.value = false
}

function toggleStepExpand(key: string) {
  expandedSteps[key] = !expandedSteps[key]
}

function isStepsOpen(msg: ChatItem): boolean {
  const val = stepsOpenMap[msg.id]
  return val !== undefined ? val : Boolean(msg.loading)
}

function toggleStepsDrawer(msg: ChatItem) {
  stepsOpenMap[msg.id] = !isStepsOpen(msg)
}

function doneStepCount(steps: AgentStepEvent[]): number {
  return steps.filter((s) => s.status !== 'running').length
}

function passStepCount(steps: AgentStepEvent[]): number {
  return steps.filter((s) => s.status === 'success').length
}

function failStepCount(steps: AgentStepEvent[]): number {
  return steps.filter((s) => s.status !== 'running' && s.status !== 'success').length
}

function stepRowClass(status: AgentStepEvent['status']) {
  if (status === 'running') return 'is-running'
  if (status === 'success') return 'is-pass'
  return 'is-fail'
}

function getThinkText(msg: ChatItem): string {
  const plan = msg.steps?.find((s) => s.type === 'PLAN' && s.detail)
  return plan?.detail?.think || ''
}

function failedCount(report: InspectionReport): number {
  return parseReportFindings(report).filter((f) => !isFindingPassed(f)).length
}

async function handleDownloadPdf(report: InspectionReport) {
  if (downloadingId.value === report.id) return
  downloadingId.value = report.id
  try {
    await exportReportToPdf(report)
  } finally {
    downloadingId.value = null
  }
}

function scrollToBottom() {
  nextTick(() => {
    if (chatScrollRef.value) {
      chatScrollRef.value.scrollTop = chatScrollRef.value.scrollHeight
    }
  })
}

function onKeydown(e: KeyboardEvent) {
  if (e.key === 'Enter' && !e.shiftKey) {
    e.preventDefault()
    sendMessage(inputText.value, 'AGENT_CHAT')
  }
}

async function sendMessage(rawText: string, triggerType = 'AGENT_CHAT') {
  const text = rawText.trim()
  if (!text || isStreaming.value) return

  inputText.value = ''
  isStreaming.value = true

  messages.value.push({
    id: 'u-' + Date.now(),
    role: 'user',
    content: text
  })

  const aiItem = reactive<ChatItem>({
    id: 'a-' + Date.now(),
    role: 'assistant',
    content: '',
    steps: [],
    report: null,
    loading: true
  })
  stepsOpenMap[aiItem.id] = true
  messages.value.push(aiItem)
  scrollToBottom()

  const forceSkills = props.selectedSkillKey !== 'AUTO' ? [props.selectedSkillKey] : undefined

  try {
    await streamAgentInspection(
      {
        sessionId: props.sessionId,
        message: text,
        modelId: selectedModelId.value,
        triggerType,
        forceSkills
      },
      {
        onRoute: (info) => {
          aiItem.modelUsed = info.modelName
          emit('route-change', info)
        },
        onStep: (step) => {
          const steps = aiItem.steps || (aiItem.steps = [])
          const idx = steps.findIndex((s) => s.stepId === step.stepId)
          if (idx >= 0) steps[idx] = { ...steps[idx], ...step }
          else steps.push(step)
          emit('step-event', step)
          scrollToBottom()
        },
        onReply: (payload) => {
          aiItem.content = payload.content
          if (payload.modelUsed) aiItem.modelUsed = payload.modelUsed
          aiItem.loading = false
          stepsOpenMap[aiItem.id] = false
          emit('reply-done')
          scrollToBottom()
        },
        onReport: (payload) => {
          aiItem.report = payload.report
          aiItem.reportId = payload.report.id
          aiItem.content = payload.report.tldrSummary
          aiItem.modelUsed = payload.report.modelUsed
          aiItem.loading = false
          stepsOpenMap[aiItem.id] = false
          emit('report-created', payload.report)
          scrollToBottom()
        },
        onDone: () => {
          aiItem.loading = false
          stepsOpenMap[aiItem.id] = false
          scrollToBottom()
        },
        onError: (errMsg) => {
          aiItem.content = '执行出错：' + errMsg
          aiItem.loading = false
          stepsOpenMap[aiItem.id] = false
          scrollToBottom()
        }
      }
    )
  } catch (e: any) {
    aiItem.content = '请求失败：' + (e?.message || '未知错误')
    aiItem.loading = false
    stepsOpenMap[aiItem.id] = false
  } finally {
    isStreaming.value = false
  }
}

async function loadHistory() {
  try {
    const rows = await api.getChatHistory(props.sessionId)
    messages.value = rows.map((r: any) => {
      let parsedSteps: AgentStepEvent[] = []
      if (r.stepsJson) {
        try {
          parsedSteps = JSON.parse(r.stepsJson)
        } catch {}
      }
      const id = String(r.id)
      stepsOpenMap[id] = false
      return {
        id,
        role: r.role,
        content: r.content,
        steps: parsedSteps,
        reportId: r.reportId,
        modelUsed: r.modelUsed,
        loading: false
      }
    })
    scrollToBottom()
  } catch {
    messages.value = []
  }
}

async function clearCurrentChat() {
  if (!messages.value.length) return
  await api.clearChatHistory(props.sessionId)
  messages.value = []
}

function handleDocClick() {
  skillMenuOpen.value = false
}

onMounted(async () => {
  document.addEventListener('click', handleDocClick)
  try {
    presets.value = await api.getAgentPresets()
  } catch {}
  await loadHistory()
})

onUnmounted(() => {
  document.removeEventListener('click', handleDocClick)
})
</script>

<style scoped>
.rightpanel {
  flex: none;
  min-width: 360px;
  background: var(--panel);
  border-left: 1px solid var(--border);
  display: flex;
  flex-direction: column;
  height: 100%;
  overflow: hidden;
  transition: width 0.16s ease;
}

.rp-head {
  height: 38px;
  min-height: 38px;
  display: flex;
  align-items: center;
  gap: 8px;
  padding: 0 12px;
  border-bottom: 1px solid var(--border);
  background: var(--sidebar);
}

.rp-title {
  display: inline-flex;
  align-items: center;
  gap: 7px;
  font-weight: 600;
  font-size: 13px;
}

.run-pill {
  font-size: 11px;
  padding: 1px 7px;
  border-radius: 999px;
  color: var(--accent2);
  background: var(--accent2-soft);
}

.rp-head-actions {
  margin-left: auto;
  display: flex;
  align-items: center;
  gap: 3px;
}

.rp-ic-btn {
  width: 26px;
  height: 26px;
  border-radius: 6px;
  border: none;
  background: transparent;
  color: var(--sub);
  cursor: pointer;
  display: inline-flex;
  align-items: center;
  justify-content: center;
}

.rp-ic-btn:hover {
  background: var(--panel2);
  color: var(--text);
}

.chat-scroll {
  flex: 1;
  min-height: 0;
  overflow-y: auto;
  padding: 16px 14px;
  display: flex;
  flex-direction: column;
  gap: 14px;
}

.empty-welcome {
  margin: auto;
  text-align: center;
  max-width: 300px;
  padding: 20px 6px;
}

.big-logo {
  width: 48px;
  height: 48px;
  border-radius: 14px;
  margin: 0 auto 12px;
  background: linear-gradient(135deg, var(--accent), var(--accent2));
  color: #fff;
  display: flex;
  align-items: center;
  justify-content: center;
}

.empty-welcome h2 {
  margin: 0 0 6px;
  font-size: 16px;
  font-weight: 600;
}

.empty-welcome p {
  margin: 0;
  font-size: 12.5px;
  line-height: 1.65;
  color: var(--sub);
}

.msg-row {
  display: flex;
  gap: 9px;
}

.msg-row.is-me {
  flex-direction: row-reverse;
}

.msg-av {
  width: 28px;
  height: 28px;
  border-radius: 8px;
  flex-shrink: 0;
  display: flex;
  align-items: center;
  justify-content: center;
  color: #fff;
  background: linear-gradient(135deg, var(--accent), var(--accent2));
}

.msg-row.is-me .msg-av {
  background: linear-gradient(135deg, var(--violet), #6366f1);
}

.msg-body {
  flex: 1;
  min-width: 0;
  max-width: 90%;
  background: var(--bubble);
  border: 1px solid var(--border);
  border-radius: 12px;
  padding: 10px 12px;
  display: flex;
  flex-direction: column;
  gap: 8px;
}

.msg-row.is-me .msg-body {
  flex: 0 1 auto;
  background: var(--user-bubble);
  border-color: transparent;
  color: #fff;
}

.user-text {
  font-size: 13px;
  line-height: 1.55;
  white-space: pre-wrap;
}

.thinking-inline {
  display: inline-flex;
  align-items: center;
  gap: 7px;
  font-size: 12.5px;
  color: var(--sub);
}

.steps-drawer {
  display: flex;
  flex-direction: column;
  gap: 6px;
}

.steps-toggle {
  width: 100%;
  display: flex;
  align-items: center;
  gap: 6px;
  padding: 5px 9px;
  border-radius: 8px;
  border: 1px solid var(--border);
  background: var(--panel);
  color: var(--sub);
  font-size: 11.5px;
  line-height: 1.4;
  cursor: pointer;
  text-align: left;
  transition: border-color 0.15s ease, color 0.15s ease, background 0.15s ease;
}

.steps-toggle:hover {
  border-color: var(--border-strong);
  color: var(--text);
  background: var(--panel2);
}

.steps-toggle.is-running {
  border-color: var(--accent2-soft);
  color: var(--text);
}

.steps-toggle.has-fail {
  border-color: var(--critical-border);
}

.steps-toggle-text {
  flex: 1;
  min-width: 0;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.steps-chevron {
  flex-shrink: 0;
  color: var(--sub2);
  transform: rotate(-90deg);
  transition: transform 0.16s ease;
}

.steps-chevron.open {
  transform: rotate(0deg);
}

.steps-body {
  display: flex;
  flex-direction: column;
  gap: 6px;
}

.think-line {
  display: flex;
  align-items: flex-start;
  gap: 6px;
  font-size: 12px;
  line-height: 1.5;
  color: var(--sub);
  padding: 6px 8px;
  border-radius: 7px;
  background: var(--panel2);
}

.step-list {
  display: flex;
  flex-direction: column;
  gap: 5px;
}

.step-row {
  border: 1px solid var(--border);
  border-radius: 7px;
  padding: 5px 8px;
  background: var(--panel);
  cursor: pointer;
}

.step-row.is-fail {
  background: var(--critical-bg);
  border-color: var(--critical-border);
}

.step-top {
  display: flex;
  align-items: center;
  gap: 6px;
  font-size: 12px;
}

.step-pill {
  font-size: 10.5px;
  font-weight: 600;
  padding: 1px 6px;
  border-radius: 999px;
  white-space: nowrap;
  flex-shrink: 0;
}

.step-pill.is-pass {
  color: var(--healthy);
  background: var(--healthy-bg);
  border: 1px solid var(--healthy-border);
}

.step-pill.is-fail {
  color: var(--critical);
  background: var(--critical-bg);
  border: 1px solid var(--critical-border);
}

.step-pill.is-running {
  color: var(--sub);
  background: var(--panel2);
  border: 1px solid var(--border);
}

.step-title { font-weight: 600; color: var(--text); flex-shrink: 0; }
.step-res { color: var(--sub); flex: 1; min-width: 0; overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
.step-ms { color: var(--sub2); font-size: 10.5px; flex-shrink: 0; }

.step-expand {
  margin-top: 6px;
  padding-top: 6px;
  border-top: 1px dashed var(--border);
  display: flex;
  flex-direction: column;
  gap: 5px;
}

.step-cmd {
  font-size: 11px;
  color: var(--accent2);
  background: var(--chrome);
  padding: 3px 7px;
  border-radius: 5px;
  overflow-x: auto;
}

.step-raw {
  margin: 0;
  padding: 7px;
  border-radius: 6px;
  background: var(--chrome);
  color: var(--sub);
  font-size: 11px;
  max-height: 130px;
  overflow: auto;
}

.report-card {
  border: 1px solid var(--border-strong);
  border-radius: 10px;
  background: var(--panel);
  padding: 11px;
  display: flex;
  flex-direction: column;
  gap: 9px;
}

.rc-head { display: flex; align-items: flex-start; gap: 8px; }
.rc-status {
  display: inline-flex;
  align-items: center;
  gap: 4px;
  font-size: 11.5px;
  font-weight: 600;
  padding: 2px 8px;
  border-radius: 999px;
  white-space: nowrap;
  flex-shrink: 0;
}
.rc-status.is-pass { color: var(--healthy); background: var(--healthy-bg); border: 1px solid var(--healthy-border); }
.rc-status.is-fail { color: var(--critical); background: var(--critical-bg); border: 1px solid var(--critical-border); }
.rc-tldr { margin: 0; font-size: 12.5px; line-height: 1.5; color: var(--text); }

.mini-table-wrap { overflow-x: auto; }
.mini-table { width: 100%; border-collapse: collapse; font-size: 12px; }
.mini-table th, .mini-table td { padding: 5px 6px; border-bottom: 1px solid var(--border); text-align: left; }
.mini-table th { font-size: 11px; font-weight: 600; color: var(--sub2); }
.mini-table tr.row-bad td { background: var(--critical-bg); color: var(--critical); font-weight: 600; }
.mini-table tr.row-warn td { background: var(--attention-bg); color: var(--attention); font-weight: 600; }
.col-st { text-align: right !important; white-space: nowrap; }

.rep-pill {
  font-size: 10.5px;
  font-weight: 600;
  padding: 1px 7px;
  border-radius: 999px;
  white-space: nowrap;
}
.rep-ok { color: var(--healthy); background: var(--healthy-bg); border: 1px solid var(--healthy-border); }
.rep-warn { color: var(--attention); background: var(--attention-bg); border: 1px solid var(--attention-border); }
.rep-bad { color: var(--critical); background: var(--critical-bg); border: 1px solid var(--critical-border); }

.rc-actions { display: flex; gap: 8px; flex-wrap: wrap; }

.chat-answer {
  display: flex;
  flex-direction: column;
  gap: 6px;
}

.answer-text {
  margin: 0;
  font-size: 13px;
  line-height: 1.65;
  color: var(--text);
  white-space: pre-wrap;
}

.answer-foot {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
  font-size: 11px;
  color: var(--sub2);
}

.link-btn {
  border: none;
  background: transparent;
  color: var(--accent2);
  font-size: 11.5px;
  cursor: pointer;
  padding: 0;
}

.link-btn:hover { text-decoration: underline; }

/* 底部输入区 */
.composer {
  padding: 8px 12px 12px;
  border-top: 1px solid var(--border);
  background: var(--sidebar);
  display: flex;
  flex-direction: column;
  gap: 7px;
}

.quick-strip {
  display: flex;
  gap: 6px;
  overflow-x: auto;
  padding-bottom: 2px;
}

.q-chip {
  font-size: 11.5px;
  padding: 4px 10px;
  border-radius: 999px;
  border: 1px solid var(--border);
  background: var(--panel2);
  color: var(--sub);
  cursor: pointer;
  white-space: nowrap;
  flex-shrink: 0;
}

.q-chip:hover:not(:disabled) {
  border-color: var(--accent2);
  color: var(--text);
}

.composer-box {
  background: var(--panel);
  border: 1px solid var(--border);
  border-radius: 11px;
  padding: 8px 10px;
}

.composer-input {
  width: 100%;
  background: transparent;
  border: none;
  outline: none;
  color: var(--text);
  font-size: 13px;
  line-height: 1.5;
  resize: none;
}

.composer-row {
  display: flex;
  align-items: center;
  gap: 7px;
  margin-top: 6px;
}

.sk-dropdown-wrap { position: relative; }

.skbtn {
  display: inline-flex;
  align-items: center;
  gap: 4px;
  height: 28px;
  background: var(--panel2);
  border: 1px solid var(--border);
  color: var(--sub);
  border-radius: 7px;
  padding: 0 8px;
  font-size: 11.5px;
  cursor: pointer;
  max-width: 148px;
}

.skbtn span { overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
.skbtn:hover { color: var(--text); border-color: var(--accent); }

.skmenu {
  position: absolute;
  bottom: calc(100% + 6px);
  left: 0;
  width: 240px;
  max-height: 240px;
  overflow-y: auto;
  background: var(--panel);
  border: 1px solid var(--border-strong);
  border-radius: 10px;
  padding: 5px;
  z-index: 40;
  box-shadow: var(--shadow-md);
  display: flex;
  flex-direction: column;
  gap: 2px;
}

.skopt {
  width: 100%;
  display: flex;
  align-items: center;
  gap: 7px;
  padding: 7px 9px;
  border: none;
  border-radius: 7px;
  background: transparent;
  color: var(--sub);
  font-size: 12px;
  cursor: pointer;
  text-align: left;
}

.skopt:hover, .skopt.active { background: var(--panel2); color: var(--text); }

.ic-btn {
  width: 28px;
  height: 28px;
  border-radius: 7px;
  border: 1px solid var(--border);
  background: var(--panel2);
  color: var(--sub);
  display: inline-flex;
  align-items: center;
  justify-content: center;
  cursor: pointer;
}

.ic-btn.on { color: var(--accent2); border-color: var(--accent2); background: var(--accent2-soft); }

.model-sel {
  max-width: 165px;
  height: 28px;
  background: var(--panel2);
  border: 1px solid var(--border);
  color: var(--text);
  border-radius: 7px;
  font-size: 11.5px;
  padding: 0 7px;
  outline: none;
}

.spacer { flex: 1; }

.send-btn {
  width: 30px;
  height: 30px;
  border-radius: 8px;
  border: none;
  background: linear-gradient(135deg, var(--accent), var(--accent2));
  color: #fff;
  cursor: pointer;
  display: inline-flex;
  align-items: center;
  justify-content: center;
}

.send-btn:disabled { opacity: 0.45; cursor: not-allowed; }

.teal-ic { color: var(--accent2); }
.blue-ic { color: var(--accent); }
.violet-ic { color: var(--violet); flex-shrink: 0; margin-top: 2px; }
.pass-ic { color: var(--healthy); flex-shrink: 0; }
.fail-ic { color: var(--critical); flex-shrink: 0; }
.muted-ic { color: var(--sub2); flex-shrink: 0; }
.spin { animation: spin 0.9s linear infinite; }
@keyframes spin { to { transform: rotate(360deg); } }
</style>
