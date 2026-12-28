<template>
  <div class="ide-root">
    <!-- 顶部全局操作栏（零导航重叠：只放品牌与全局动作） -->
    <header class="menubar no-print">
      <div class="m-brand">
        <span class="m-logo"><Bot :size="14" /></span>
        <span class="m-title">本机智能巡检</span>
      </div>

      <div class="m-right">
        <button type="button" class="m-model-pill" title="切换当前推理模型" @click="activeTab = 'models'">
          <Brain :size="12" class="teal-ic" />
          <span>{{ activeModelShortName }}</span>
        </button>

        <button type="button" class="m-agents" @click="triggerOneClickCheckup">
          <Sparkles :size="13" />
          <span>巡检本机</span>
        </button>

        <button
          type="button"
          class="m-drawer-btn"
          :class="{ active: rightOpen }"
          title="弹出或收起智能巡检助手"
          @click="rightOpen = !rightOpen"
        >
          <MessageSquare :size="13" />
          <span>{{ rightOpen ? '收起助手' : '打开助手' }}</span>
        </button>

        <button
          type="button"
          class="m-ic"
          :class="{ active: bottomOpen }"
          title="展开或收起底部输出栏"
          @click="bottomOpen = !bottomOpen"
        >
          <Terminal :size="14" />
        </button>

        <button
          type="button"
          class="m-ic"
          :title="theme === 'dark' ? '切换浅色' : '切换深色'"
          @click="toggleTheme"
        >
          <Sun v-if="theme === 'light'" :size="14" />
          <Moon v-else :size="14" />
        </button>
      </div>
    </header>

    <!-- 主体：唯一左侧主导航 + 纯净中间工作区 + 右侧可弹出/可放大抽屉 -->
    <div class="ide-app">
      <!-- 左侧栏（唯一主导航 + 会话历史） -->
      <aside class="sidebar no-print" :style="{ width: leftWidth + 'px' }">
        <div class="side-scroll">
          <div class="side-section-label">工作区</div>
          <button
            v-for="item in navItems"
            :key="item.key"
            type="button"
            class="tree-item"
            :class="{ active: activeTab === item.key }"
            @click="activeTab = item.key"
          >
            <component :is="item.icon" :size="14" :style="{ color: item.color }" />
            <span>{{ item.label }}</span>
            <span v-if="item.key === 'skills'" class="tree-count">{{ enabledSkillsCount }}/{{ skills.length }}</span>
          </button>

          <div class="side-section-label" style="margin-top: 14px">会话</div>
          <button type="button" class="newchat-btn" @click="startNewSession">
            <Plus :size="13" />
            <span>新建会话</span>
          </button>

          <div class="history-list">
            <button
              v-for="s in sessions"
              :key="s.sessionId"
              type="button"
              class="sess-row"
              :class="{ active: currentSessionId === s.sessionId && rightOpen }"
              @click="selectSession(s)"
            >
              <span class="sess-dot" />
              <span class="sess-title" :title="s.title">{{ s.title }}</span>
              <span class="sess-time">{{ formatShortTime(s.updatedAt) }}</span>
            </button>
            <div v-if="!sessions.length" class="sess-empty">暂无历史会话</div>
          </div>
        </div>

        <div class="side-user">
          <div class="user-av"><Monitor :size="14" /></div>
          <div class="user-meta">
            <div class="user-nm">本机节点</div>
            <div class="user-rl"><span class="online-dot" />在线</div>
          </div>
        </div>
      </aside>

      <div class="gutter no-print" :class="{ active: dragging === 'left' }" @mousedown="startDrag('left', $event)" />

      <!-- 中间主内容区（已移除重复顶栏 Tab！） -->
      <main class="main-pane">
        <div class="center-view-area" :class="{ 'is-flush': activeTab === 'reports' }">
          <DashboardView
            v-if="activeTab === 'dashboard'"
            :refresh-key="refreshKey"
            @ask-agent="handleAskAgent"
            @view-report="handleViewReport"
          />
          <ReportsView
            v-else-if="activeTab === 'reports'"
            :refresh-key="refreshKey"
            :selected-report-id="selectedReportId"
            @ask-agent="handleAskAgent"
          />
          <SkillsView
            v-else-if="activeTab === 'skills'"
            @updated="loadSkills"
            @use-skill="handleUseSkill"
          />
          <TasksView
            v-else-if="activeTab === 'tasks'"
            @view-report="handleViewReport"
          />
          <ModelsView
            v-else-if="activeTab === 'models'"
            @updated="loadModels"
          />
          <LogsView
            v-else-if="activeTab === 'logs'"
            :refresh-key="refreshKey"
            @ask-agent="handleAskAgent"
          />
        </div>

        <!-- 底部可折叠面板（输出：绿通过 / 红不通过） -->
        <section v-if="bottomOpen" class="bpanel no-print">
          <div class="bp-tabs">
            <button
              type="button"
              class="bp-tab"
              :class="{ active: bottomTab === 'exec' }"
              @click="bottomTab = 'exec'"
            >
              <ListChecks :size="12" />
              <span>输出</span>
              <span v-if="failedStepCount" class="bp-count is-fail">{{ failedStepCount }}</span>
            </button>
            <button
              type="button"
              class="bp-tab"
              :class="{ active: bottomTab === 'problems' }"
              @click="bottomTab = 'problems'"
            >
              <XCircle :size="12" />
              <span>问题</span>
              <span v-if="failedFindings.length" class="bp-count is-fail">{{ failedFindings.length }}</span>
            </button>
            <button
              type="button"
              class="bp-tab"
              :class="{ active: bottomTab === 'command' }"
              @click="bottomTab = 'command'"
            >
              <Terminal :size="12" />
              <span>终端</span>
            </button>
            <div class="bp-actions">
              <button type="button" class="bp-icon-btn" @click="clearBottomLogs">清空</button>
              <button type="button" class="bp-icon-btn" title="收起面板" @click="bottomOpen = false">
                <ChevronDown :size="14" />
              </button>
            </div>
          </div>

          <div class="bp-body">
            <!-- 输出：每步严格绿通过 / 红不通过 -->
            <div v-if="bottomTab === 'exec'" class="bp-pane">
              <div v-if="!liveSteps.length" class="bp-empty">
                <span>暂无执行输出，点击右上角「巡检本机」或向助手询问本机指标时将实时显示结果。</span>
              </div>
              <div v-else class="exec-list">
                <div
                  v-for="st in liveSteps"
                  :key="st.stepId"
                  class="exec-row"
                  :class="stepRowClass(st.status)"
                >
                  <Loader2 v-if="st.status === 'running'" :size="13" class="spin muted-ic" />
                  <CheckCircle2 v-else-if="st.status === 'success'" :size="13" class="pass-ic" />
                  <XCircle v-else :size="13" class="fail-ic" />

                  <span class="step-pill" :class="stepPillClass(st.status)">
                    {{ stepStatusLabel(st.status) }}
                  </span>
                  <span class="exec-title">{{ st.title }}</span>
                  <span class="exec-summary" :title="st.summary">{{ st.summary }}</span>
                  <span v-if="st.durationMs != null" class="exec-ms mono">{{ st.durationMs }}ms</span>
                </div>
              </div>
            </div>

            <!-- 问题：列出所有不通过项 -->
            <div v-else-if="bottomTab === 'problems'" class="bp-pane">
              <div v-if="!failedFindings.length" class="bp-empty">
                <CheckCircle2 :size="16" class="pass-ic" />
                <span>最近一次巡检全部通过，暂无异常项。</span>
              </div>
              <div v-else class="problem-list">
                <button
                  v-for="f in failedFindings"
                  :key="f.skillKey"
                  type="button"
                  class="problem-row"
                  @click="activeTab = 'reports'"
                >
                  <span class="step-pill is-fail">不通过</span>
                  <strong class="prob-dim">{{ f.dimension }}</strong>
                  <span class="prob-val mono">{{ f.primaryValue }}</span>
                  <span class="prob-desc">{{ f.plainVerdict }}</span>
                </button>
              </div>
            </div>

            <!-- 终端：底层命令 -->
            <div v-else class="bp-pane mono">
              <div v-if="!liveCommands.length" class="bp-empty">
                <span>执行本机检查技能时，底层采集命令将显示在此。</span>
              </div>
              <div v-else class="cmd-list">
                <div v-for="(c, idx) in liveCommands" :key="idx" class="cmd-line" :class="{ cmt: c.comment }">
                  <span class="cmd-prompt">$</span>
                  <span>{{ c.text }}</span>
                </div>
              </div>
            </div>
          </div>
        </section>
      </main>

      <!-- 右侧可弹出 & 可拖拽 & 可放大抽屉 -->
      <div
        v-if="rightOpen && !drawerExpanded"
        class="gutter no-print"
        :class="{ active: dragging === 'right' }"
        @mousedown="startDrag('right', $event)"
      />

      <AgentDrawer
        v-if="rightOpen"
        :style="{ width: drawerExpanded ? 'min(740px, 62vw)' : rightWidth + 'px' }"
        :models="models"
        :skills="skills"
        :session-id="currentSessionId"
        :pending-prompt="pendingPrompt"
        :selected-skill-key="forcedSkillKey"
        :expanded="drawerExpanded"
        @close="rightOpen = false"
        @toggle-expand="drawerExpanded = !drawerExpanded"
        @new-session="startNewSession"
        @update-skill-key="forcedSkillKey = $event"
        @route-change="handleRouteChange"
        @step-event="handleStepEvent"
        @reply-done="loadSessions"
        @report-created="handleReportCreated"
        @view-report="handleViewReport"
      />
    </div>

    <!-- 底部状态栏 -->
    <footer class="statusbar no-print">
      <button
        type="button"
        class="sb-item"
        :class="failedFindings.length ? 'is-fail' : 'is-pass'"
        @click="openBottomTab('problems')"
      >
        <XCircle v-if="failedFindings.length" :size="12" />
        <CheckCircle2 v-else :size="12" />
        <span>{{ failedFindings.length ? `${failedFindings.length} 项不通过` : '巡检通过' }}</span>
      </button>

      <div class="sb-right">
        <button type="button" class="sb-item" @click="bottomOpen = !bottomOpen">
          <ListChecks :size="12" />
          <span>输出</span>
        </button>
        <button type="button" class="sb-item" @click="rightOpen = !rightOpen">
          <MessageSquare :size="12" />
          <span>助手</span>
        </button>
        <button type="button" class="sb-item" @click="activeTab = 'models'">
          <span>{{ activeModelShortName }}</span>
        </button>
      </div>
    </footer>
  </div>
</template>

<script setup lang="ts">
import { computed, onMounted, onUnmounted, ref } from 'vue'
import {
  Activity,
  Bot,
  Brain,
  CheckCircle2,
  ChevronDown,
  Clock,
  FileCode2,
  ListChecks,
  Loader2,
  MessageSquare,
  Monitor,
  Moon,
  Plus,
  Sparkles,
  Sun,
  Terminal,
  Wrench,
  XCircle
} from 'lucide-vue-next'
import { api } from './api/client'
import AgentDrawer from './components/AgentDrawer.vue'
import DashboardView from './views/DashboardView.vue'
import LogsView from './views/LogsView.vue'
import ModelsView from './views/ModelsView.vue'
import ReportsView from './views/ReportsView.vue'
import SkillsView from './views/SkillsView.vue'
import TasksView from './views/TasksView.vue'
import type {
  AgentStepEvent,
  ChatSessionItem,
  InspectionReport,
  LlmModel,
  ReportFinding,
  SkillDefinition
} from './types'
import { isFindingPassed, parseReportFindings } from './utils/reportDocBuilder'

type NavKey = 'dashboard' | 'reports' | 'skills' | 'tasks' | 'models' | 'logs'

const navItems: Array<{ key: NavKey; label: string; icon: any; color: string }> = [
  { key: 'dashboard', label: '中控台', icon: Activity, color: '#3b82f6' },
  { key: 'reports', label: '巡检报告', icon: FileCode2, color: '#19c2a0' },
  { key: 'skills', label: '技能管理', icon: Wrench, color: '#60a5fa' },
  { key: 'tasks', label: '定时巡检', icon: Clock, color: '#f59e0b' },
  { key: 'models', label: '模型管理', icon: Brain, color: '#a855f7' },
  { key: 'logs', label: '执行日志', icon: Terminal, color: '#94a3b8' }
]

const activeTab = ref<NavKey>('dashboard')
const rightOpen = ref(false) // 默认收起为右上角弹出按钮，按需弹出！
const drawerExpanded = ref(false)
const bottomOpen = ref(false) // 巡检执行时自动展开，平时保持大视野！
const bottomTab = ref<'exec' | 'problems' | 'command'>('exec')
const theme = ref<'dark' | 'light'>('dark')

const leftWidth = ref(216)
const rightWidth = ref(440)
const dragging = ref<'left' | 'right' | null>(null)
let dragStartX = 0
let dragStartW = 0

const models = ref<LlmModel[]>([])
const skills = ref<SkillDefinition[]>([])
const sessions = ref<ChatSessionItem[]>([])
const currentSessionId = ref('session-' + Date.now().toString(36))
const refreshKey = ref(0)
const selectedReportId = ref<number | null>(null)
const pendingPrompt = ref<{ text: string; triggerType?: string; ts: number } | null>(null)
const forcedSkillKey = ref<string>('AUTO')

const liveSteps = ref<AgentStepEvent[]>([])
const liveCommands = ref<Array<{ text: string; comment?: boolean }>>([])
const latestReport = ref<InspectionReport | null>(null)

const enabledSkillsCount = computed(() => skills.value.filter((s) => s.enabled).length)

const activeModel = computed<LlmModel | null>(() => {
  const enabled = models.value.filter((m) => m.enabled)
  if (!enabled.length) return null
  return enabled.find((m) => m.isDefault) ?? enabled[0]
})

const activeModelShortName = computed(() => {
  if (!activeModel.value) return '内置巡检引擎'
  return activeModel.value.name.replace(/（.*?）/g, '').trim()
})

const failedFindings = computed<ReportFinding[]>(() => {
  if (!latestReport.value) return []
  return parseReportFindings(latestReport.value).filter((f) => !isFindingPassed(f))
})

const failedStepCount = computed(
  () => liveSteps.value.filter((s) => s.status === 'error' || s.status === 'warning').length
)

function stepRowClass(status: AgentStepEvent['status']) {
  if (status === 'running') return 'is-running'
  if (status === 'success') return 'is-pass'
  return 'is-fail'
}

function stepPillClass(status: AgentStepEvent['status']) {
  if (status === 'running') return 'is-running'
  if (status === 'success') return 'is-pass'
  return 'is-fail'
}

function stepStatusLabel(status: AgentStepEvent['status']) {
  if (status === 'running') return '执行中'
  if (status === 'success') return '通过'
  return '不通过'
}

function applyTheme(t: 'dark' | 'light') {
  theme.value = t
  document.documentElement.setAttribute('data-theme', t === 'light' ? 'light' : '')
  try {
    localStorage.setItem('aibot-theme', t)
  } catch {}
}

function toggleTheme() {
  applyTheme(theme.value === 'dark' ? 'light' : 'dark')
}

function openBottomTab(tab: 'exec' | 'problems' | 'command') {
  bottomOpen.value = true
  bottomTab.value = tab
}

function clearBottomLogs() {
  liveSteps.value = []
  liveCommands.value = []
}

function triggerOneClickCheckup() {
  handleAskAgent('巡检本机服务器，生成标准服务器指标报告', 'ONE_CLICK')
}

function handleAskAgent(prompt: string, triggerType = 'QUICK_CHECK') {
  rightOpen.value = true
  pendingPrompt.value = { text: prompt, triggerType, ts: Date.now() }
}

function handleUseSkill(skill: SkillDefinition) {
  forcedSkillKey.value = skill.skillKey
  rightOpen.value = true
  pendingPrompt.value = {
    text: `使用「${skill.name}」检查我本机状态`,
    triggerType: 'QUICK_CHECK',
    ts: Date.now()
  }
}

function handleRouteChange(info: { mode: 'CHAT' | 'QUERY_SKILL' | 'REPORT'; modelName: string }) {
  // Only open & reset bottom output panel when actually executing host inspection skills!
  if (info.mode === 'QUERY_SKILL' || info.mode === 'REPORT') {
    liveSteps.value = []
    liveCommands.value = [{ text: `# mode=${info.mode} · model=${info.modelName}`, comment: true }]
    bottomOpen.value = true
    bottomTab.value = 'exec'
  }
}

function handleStepEvent(step: AgentStepEvent) {
  const idx = liveSteps.value.findIndex((s) => s.stepId === step.stepId)
  if (idx >= 0) {
    liveSteps.value[idx] = { ...liveSteps.value[idx], ...step }
  } else {
    liveSteps.value.push({ ...step })
  }
  if (step.command && step.type !== 'SKILL_DONE' && step.type !== 'SYNTHESIS_DONE') {
    liveCommands.value.push({ text: step.command })
  }
}

function handleReportCreated(report: InspectionReport) {
  latestReport.value = report
  liveCommands.value.push({ text: `# 报告 XJ${report.id} 已生成`, comment: true })
  selectedReportId.value = report.id
  activeTab.value = 'reports'
  refreshKey.value += 1
  loadSessions()
}

function handleViewReport(reportId: number) {
  selectedReportId.value = reportId
  activeTab.value = 'reports'
  refreshKey.value += 1
}

function startNewSession() {
  currentSessionId.value = 'session-' + Date.now().toString(36)
  forcedSkillKey.value = 'AUTO'
  rightOpen.value = true
}

function selectSession(s: ChatSessionItem) {
  currentSessionId.value = s.sessionId
  rightOpen.value = true
  if (s.latestReportId) {
    selectedReportId.value = s.latestReportId
  }
}

function formatShortTime(ts?: string) {
  if (!ts) return ''
  return ts.length >= 16 ? ts.slice(11, 16) : ts
}

function startDrag(side: 'left' | 'right', e: MouseEvent) {
  dragging.value = side
  dragStartX = e.clientX
  dragStartW = side === 'left' ? leftWidth.value : rightWidth.value
  document.body.style.cursor = 'col-resize'
  document.body.style.userSelect = 'none'
}

function onMouseMove(e: MouseEvent) {
  if (!dragging.value) return
  if (dragging.value === 'left') {
    leftWidth.value = Math.max(185, Math.min(320, dragStartW + (e.clientX - dragStartX)))
  } else {
    rightWidth.value = Math.max(360, Math.min(740, dragStartW - (e.clientX - dragStartX)))
  }
}

function onMouseUp() {
  if (!dragging.value) return
  dragging.value = null
  document.body.style.cursor = ''
  document.body.style.userSelect = ''
}

async function loadModels() {
  try {
    models.value = await api.listModels()
  } catch {
    models.value = []
  }
}

async function loadSkills() {
  try {
    skills.value = await api.listSkills()
  } catch {
    skills.value = []
  }
}

async function loadSessions() {
  try {
    sessions.value = await api.listChatSessions()
  } catch {
    sessions.value = []
  }
}

async function loadInitialLatestReport() {
  try {
    const reports = await api.listReports()
    if (reports.length) {
      latestReport.value = reports[0]
      selectedReportId.value = reports[0].id
    }
  } catch {}
}

onMounted(() => {
  try {
    const saved = localStorage.getItem('aibot-theme')
    applyTheme(saved === 'light' ? 'light' : 'dark')
  } catch {
    applyTheme('dark')
  }
  window.addEventListener('mousemove', onMouseMove)
  window.addEventListener('mouseup', onMouseUp)
  loadModels()
  loadSkills()
  loadSessions()
  loadInitialLatestReport()
})

onUnmounted(() => {
  window.removeEventListener('mousemove', onMouseMove)
  window.removeEventListener('mouseup', onMouseUp)
})
</script>

<style scoped>
.ide-root {
  display: flex;
  flex-direction: column;
  height: 100vh;
  width: 100vw;
  overflow: hidden;
  background: var(--bg);
}

/* 顶部全局操作栏 */
.menubar {
  height: 42px;
  min-height: 42px;
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 10px;
  padding: 0 14px;
  background: var(--chrome);
  border-bottom: 1px solid var(--border);
  font-size: 12.5px;
}

.m-brand {
  display: flex;
  align-items: center;
  gap: 8px;
  font-weight: 600;
  color: var(--text);
}

.m-logo {
  width: 25px;
  height: 25px;
  border-radius: 7px;
  background: linear-gradient(135deg, var(--accent), var(--accent2));
  color: #fff;
  display: inline-flex;
  align-items: center;
  justify-content: center;
}

.m-right {
  display: flex;
  align-items: center;
  gap: 8px;
}

.m-model-pill {
  display: inline-flex;
  align-items: center;
  gap: 5px;
  height: 28px;
  padding: 0 10px;
  border-radius: 999px;
  border: 1px solid var(--border);
  background: var(--panel2);
  color: var(--sub);
  font-size: 12px;
  cursor: pointer;
}

.m-model-pill:hover {
  color: var(--text);
  border-color: var(--accent);
}

.m-agents {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  height: 28px;
  background: linear-gradient(135deg, var(--accent), var(--accent2));
  color: #fff;
  border: none;
  border-radius: 7px;
  padding: 0 12px;
  font-size: 12px;
  font-weight: 600;
  cursor: pointer;
}

.m-agents:hover {
  filter: brightness(1.08);
}

.m-drawer-btn {
  display: inline-flex;
  align-items: center;
  gap: 5px;
  height: 28px;
  padding: 0 10px;
  border-radius: 7px;
  border: 1px solid var(--border);
  background: var(--panel2);
  color: var(--text);
  font-size: 12px;
  font-weight: 500;
  cursor: pointer;
}

.m-drawer-btn:hover,
.m-drawer-btn.active {
  border-color: var(--accent2);
  color: var(--accent2);
  background: var(--accent2-soft);
}

.m-ic {
  width: 28px;
  height: 28px;
  display: inline-flex;
  align-items: center;
  justify-content: center;
  border: 1px solid transparent;
  border-radius: 6px;
  background: transparent;
  color: var(--sub);
  cursor: pointer;
}

.m-ic:hover,
.m-ic.active {
  background: var(--panel2);
  color: var(--text);
  border-color: var(--border);
}

/* 主体 */
.ide-app {
  flex: 1;
  min-height: 0;
  display: flex;
  overflow: hidden;
}

.sidebar {
  flex: none;
  background: var(--sidebar);
  border-right: 1px solid var(--border);
  display: flex;
  flex-direction: column;
  min-width: 185px;
}

.side-scroll {
  flex: 1;
  overflow-y: auto;
  padding: 12px 0 10px;
}

.side-section-label {
  padding: 4px 14px 6px;
  font-size: 11px;
  font-weight: 600;
  color: var(--sub2);
}

.tree-item {
  width: calc(100% - 14px);
  display: flex;
  align-items: center;
  gap: 9px;
  padding: 8px 11px;
  margin: 2px 7px;
  font-size: 13px;
  color: var(--sub);
  background: transparent;
  border: none;
  border-radius: 8px;
  cursor: pointer;
  text-align: left;
  transition: background 0.12s ease, color 0.12s ease;
}

.tree-item:hover {
  background: var(--panel2);
  color: var(--text);
}

.tree-item.active {
  background: var(--accent-soft);
  color: var(--text);
  font-weight: 600;
  box-shadow: inset 3px 0 0 var(--accent2);
}

.tree-count {
  margin-left: auto;
  font-size: 11px;
  color: var(--sub2);
}

.newchat-btn {
  width: calc(100% - 20px);
  margin: 2px 10px 8px;
  padding: 7px 10px;
  border-radius: 8px;
  background: var(--panel2);
  color: var(--text);
  border: 1px solid var(--border);
  font-size: 12.5px;
  font-weight: 500;
  cursor: pointer;
  display: flex;
  align-items: center;
  justify-content: center;
  gap: 6px;
}

.newchat-btn:hover {
  border-color: var(--accent2);
  color: var(--accent2);
}

.history-list {
  display: flex;
  flex-direction: column;
  gap: 2px;
  padding: 0 7px;
}

.sess-row {
  width: 100%;
  display: flex;
  align-items: center;
  gap: 8px;
  padding: 7px 9px;
  border: none;
  border-radius: 7px;
  background: transparent;
  color: var(--sub);
  font-size: 12px;
  cursor: pointer;
  text-align: left;
}

.sess-row:hover,
.sess-row.active {
  background: var(--panel2);
  color: var(--text);
}

.sess-dot {
  width: 6px;
  height: 6px;
  border-radius: 50%;
  background: var(--emerald);
  flex-shrink: 0;
}

.sess-title {
  flex: 1;
  min-width: 0;
  white-space: nowrap;
  overflow: hidden;
  text-overflow: ellipsis;
}

.sess-time {
  font-size: 10.5px;
  color: var(--sub2);
  flex-shrink: 0;
}

.sess-empty {
  padding: 10px;
  font-size: 12px;
  color: var(--sub2);
  text-align: center;
}

.side-user {
  display: flex;
  align-items: center;
  gap: 10px;
  padding: 10px 14px;
  border-top: 1px solid var(--border);
}

.user-av {
  width: 28px;
  height: 28px;
  border-radius: 50%;
  background: linear-gradient(135deg, var(--violet), var(--accent));
  display: flex;
  align-items: center;
  justify-content: center;
  color: #fff;
  flex-shrink: 0;
}

.user-nm { font-size: 12.5px; font-weight: 600; }
.user-rl { display: flex; align-items: center; gap: 5px; font-size: 11px; color: var(--sub2); }
.online-dot { width: 6px; height: 6px; border-radius: 50%; background: var(--emerald); }

.gutter {
  flex: none;
  width: 4px;
  cursor: col-resize;
  background: transparent;
  z-index: 10;
  transition: background 0.12s;
}

.gutter:hover,
.gutter.active {
  background: var(--accent2);
}

.main-pane {
  flex: 1;
  min-width: 0;
  display: flex;
  flex-direction: column;
  overflow: hidden;
}

.center-view-area {
  flex: 1;
  min-height: 0;
  overflow-y: auto;
  padding: 16px 18px 24px;
  container-type: inline-size;
}

.center-view-area.is-flush {
  padding: 0;
  overflow: hidden;
  display: flex;
  flex-direction: column;
}

/* 底部输出面板 */
.bpanel {
  height: 192px;
  min-height: 140px;
  border-top: 1px solid var(--border);
  background: var(--panel);
  display: flex;
  flex-direction: column;
}

.bp-tabs {
  display: flex;
  align-items: stretch;
  height: 34px;
  min-height: 34px;
  border-bottom: 1px solid var(--border);
  background: var(--sidebar);
}

.bp-tab {
  border: none;
  background: transparent;
  color: var(--sub);
  font-size: 12px;
  cursor: pointer;
  padding: 0 13px;
  display: inline-flex;
  align-items: center;
  gap: 6px;
  border-bottom: 2px solid transparent;
}

.bp-tab:hover { color: var(--text); }
.bp-tab.active { color: var(--text); border-bottom-color: var(--accent2); font-weight: 600; }

.bp-count {
  font-size: 10.5px;
  padding: 0 6px;
  border-radius: 999px;
  font-weight: 600;
}

.bp-count.is-fail {
  background: var(--critical-bg);
  color: var(--critical);
}

.bp-actions {
  margin-left: auto;
  display: flex;
  align-items: center;
  gap: 6px;
  padding-right: 10px;
}

.bp-icon-btn {
  border: none;
  background: transparent;
  color: var(--sub2);
  font-size: 11.5px;
  cursor: pointer;
  display: inline-flex;
  align-items: center;
  padding: 2px 6px;
  border-radius: 5px;
}

.bp-icon-btn:hover { color: var(--text); background: var(--panel2); }

.bp-body {
  flex: 1;
  min-height: 0;
  overflow-y: auto;
  padding: 8px 14px;
}

.bp-pane { height: 100%; }

.bp-empty {
  height: 100%;
  display: flex;
  align-items: center;
  justify-content: center;
  gap: 8px;
  color: var(--sub2);
  font-size: 12.5px;
}

.exec-list,
.problem-list,
.cmd-list {
  display: flex;
  flex-direction: column;
  gap: 4px;
}

.exec-row {
  display: flex;
  align-items: center;
  gap: 8px;
  font-size: 12px;
  padding: 5px 8px;
  border-radius: 6px;
  border: 1px solid transparent;
}

.exec-row.is-fail {
  background: var(--critical-bg);
  border-color: var(--critical-border);
}

.step-pill {
  font-size: 11px;
  font-weight: 600;
  padding: 1px 7px;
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

.exec-title { font-weight: 600; color: var(--text); flex-shrink: 0; }
.exec-summary { color: var(--sub); flex: 1; overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
.exec-ms { color: var(--sub2); font-size: 11px; flex-shrink: 0; }

.problem-row {
  width: 100%;
  display: flex;
  align-items: center;
  gap: 9px;
  padding: 6px 9px;
  border-radius: 7px;
  border: 1px solid var(--critical-border);
  background: var(--critical-bg);
  color: var(--text);
  cursor: pointer;
  font-size: 12px;
  text-align: left;
}

.prob-dim { flex-shrink: 0; }
.prob-val { color: var(--critical); flex-shrink: 0; }
.prob-desc { color: var(--sub); overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }

.cmd-line { font-size: 12px; line-height: 1.65; color: var(--text); word-break: break-all; }
.cmd-line.cmt { color: var(--sub2); }
.cmd-prompt { color: var(--accent2); margin-right: 7px; }

/* 状态栏 */
.statusbar {
  height: 25px;
  min-height: 25px;
  background: var(--chrome);
  border-top: 1px solid var(--border);
  display: flex;
  align-items: center;
  justify-content: space-between;
  padding: 0 12px;
  font-size: 11.5px;
  color: var(--sub);
}

.sb-right {
  display: flex;
  align-items: center;
  gap: 12px;
}

.sb-item {
  display: inline-flex;
  align-items: center;
  gap: 4px;
  background: transparent;
  border: none;
  color: var(--sub);
  font-size: 11.5px;
  cursor: pointer;
  padding: 0 3px;
}

.sb-item:hover { color: var(--text); }
.sb-item.is-pass { color: var(--healthy); }
.sb-item.is-fail { color: var(--critical); }

.teal-ic { color: var(--accent2); }
.pass-ic { color: var(--healthy); flex-shrink: 0; }
.fail-ic { color: var(--critical); flex-shrink: 0; }
.muted-ic { color: var(--sub2); flex-shrink: 0; }
.spin { animation: spin 0.9s linear infinite; }
@keyframes spin { to { transform: rotate(360deg); } }
</style>
