<template>
  <div class="logs-page">
    <div class="logs-head">
      <h2 class="sec-title">
        <Terminal :size="15" class="teal-ic" />
        <span>Harness 观测与执行审计</span>
      </h2>
      <div class="logs-actions">
        <button type="button" class="btn" :disabled="loading" @click="loadAll">
          <RefreshCw :size="13" :class="{ spin: loading }" /> 刷新
        </button>
        <button type="button" class="btn" @click="exportLog">
          <Download :size="13" /> 导出日志
        </button>
        <button
          type="button"
          class="btn btn-primary"
          @click="$emit('ask-agent', '检查本机 CPU、内存、磁盘、网络与进程，生成巡检报告', 'ONE_CLICK')"
        >
          <Play :size="13" /> 巡检本机
        </button>
      </div>
    </div>

    <!-- Harness 观测 KPI 卡片（来自 llm_infer_log & tool_execute_log） -->
    <section v-if="metrics" class="kpi-row">
      <div class="card kpi-card">
        <span class="kpi-k">LLM 推理次数</span>
        <strong class="kpi-v mono">{{ metrics.recentLlmCalls }}</strong>
        <span class="kpi-s">均耗时 {{ metrics.avgLlmLatencyMs }}ms</span>
      </div>
      <div class="card kpi-card">
        <span class="kpi-k">累计 Token 消耗</span>
        <strong class="kpi-v mono">{{ metrics.totalTokens.toLocaleString() }}</strong>
        <span class="kpi-s">入 {{ metrics.promptTokens }} / 出 {{ metrics.completionTokens }}</span>
      </div>
      <div class="card kpi-card">
        <span class="kpi-k">工具执行次数</span>
        <strong class="kpi-v mono">{{ metrics.recentToolCalls }}</strong>
        <span class="kpi-s">成功率 {{ metrics.toolSuccessRate }}% · 均 {{ metrics.avgToolLatencyMs }}ms</span>
      </div>
      <div class="card kpi-card">
        <span class="kpi-k">安全护栏拦截</span>
        <strong class="kpi-v mono" :class="{ 'is-warn': metrics.securityBlockedCount > 0 }">
          {{ metrics.securityBlockedCount }}
        </strong>
        <span class="kpi-s">白名单 / 沙箱 / SSRF 拦截记录</span>
      </div>
    </section>

    <div class="terminal-box mono">
      <div v-if="!logs.length" class="empty-log">
        暂无执行日志
      </div>
      <div
        v-for="(item, idx) in logs"
        :key="idx"
        class="log-line"
        :class="lineRowClass(item.level)"
      >
        <span class="ts">{{ item.timestamp || '--' }}</span>
        <span class="badge lvl-badge" :class="levelBadgeClass(item.level)">
          {{ levelLabel(item.level) }}
        </span>
        <span class="src">{{ item.source }}</span>
        <span class="msg">{{ item.message }}</span>
        <span v-if="item.command" class="cmd-inline">$ {{ item.command }}</span>
      </div>
    </div>
  </div>
</template>

<script setup lang="ts">
import { onMounted, ref, watch } from 'vue'
import { Download, Play, RefreshCw, Terminal } from 'lucide-vue-next'
import { api } from '../api/client'
import type { AuditLogEntry, HarnessMetrics } from '../types'

const props = defineProps<{ refreshKey?: number }>()
defineEmits<{ (e: 'ask-agent', prompt: string, triggerType?: string): void }>()

const logs = ref<AuditLogEntry[]>([])
const metrics = ref<HarnessMetrics | null>(null)
const loading = ref(false)

function isFailLevel(level: AuditLogEntry['level']) {
  return level === 'WARN' || level === 'ERROR'
}

function lineRowClass(level: AuditLogEntry['level']) {
  return isFailLevel(level) ? 'is-fail' : ''
}

function levelBadgeClass(level: AuditLogEntry['level']) {
  if (isFailLevel(level)) return 'badge-critical'
  if (level === 'OK') return 'badge-healthy'
  return 'badge-neutral'
}

function levelLabel(level: AuditLogEntry['level']) {
  if (level === 'ERROR') return '拦截/失败'
  if (level === 'WARN') return '异常'
  if (level === 'OK') return '通过'
  return '推理'
}

async function loadAll() {
  loading.value = true
  try {
    const [logList, metricData] = await Promise.all([
      api.getAuditLogs(),
      api.getHarnessMetrics().catch(() => null)
    ])
    logs.value = logList
    metrics.value = metricData
  } finally {
    loading.value = false
  }
}

function exportLog() {
  const content = logs.value
    .map((l) => `[${l.timestamp}] [${levelLabel(l.level)}] [${l.source}] ${l.message}${l.command ? ' | ' + l.command : ''}`)
    .join('\n')
  const blob = new Blob([content || '# 暂无执行日志'], { type: 'text/plain;charset=utf-8' })
  const url = URL.createObjectURL(blob)
  const a = document.createElement('a')
  a.href = url
  a.download = `host-inspect-${new Date().toISOString().slice(0, 10)}.log`
  a.click()
  setTimeout(() => URL.revokeObjectURL(url), 1000)
}

watch(() => props.refreshKey, () => loadAll())
onMounted(() => loadAll())
</script>

<style scoped>
.logs-page {
  display: flex;
  flex-direction: column;
  gap: 12px;
  height: 100%;
}

.logs-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  flex-wrap: wrap;
}

.sec-title {
  margin: 0;
  font-size: 15.5px;
  font-weight: 700;
  display: flex;
  align-items: center;
  gap: 7px;
}

.logs-actions {
  display: flex;
  gap: 8px;
  flex-wrap: wrap;
}

.kpi-row {
  display: grid;
  grid-template-columns: repeat(4, minmax(0, 1fr));
  gap: 10px;
}

@media (max-width: 900px) {
  .kpi-row {
    grid-template-columns: repeat(2, minmax(0, 1fr));
  }
}

.kpi-card {
  padding: 11px 13px;
  display: flex;
  flex-direction: column;
  gap: 3px;
}

.kpi-k {
  font-size: 11.5px;
  color: var(--sub);
}

.kpi-v {
  font-size: 20px;
  font-weight: 700;
  color: var(--text);
}

.kpi-v.is-warn {
  color: var(--critical);
}

.kpi-s {
  font-size: 11px;
  color: var(--sub2);
}

.terminal-box {
  flex: 1;
  min-height: 260px;
  background: var(--chrome);
  border: 1px solid var(--border);
  border-radius: 10px;
  padding: 12px 14px;
  overflow-y: auto;
  font-size: 12px;
  line-height: 1.75;
}

.empty-log {
  color: var(--sub2);
  text-align: center;
  padding: 40px 0;
}

.log-line {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 8px;
  padding: 4px 6px;
  border-radius: 5px;
  border-bottom: 1px dashed rgba(128, 128, 128, 0.14);
}

.log-line.is-fail {
  background: var(--critical-bg);
}

.ts {
  color: var(--sub2);
  font-size: 11px;
}

.lvl-badge {
  padding: 0 6px;
  font-size: 10.5px;
}

.src {
  color: var(--violet);
  font-size: 11.5px;
}

.msg {
  color: var(--text);
}

.cmd-inline {
  color: var(--accent2);
  background: var(--panel2);
  padding: 0 6px;
  border-radius: 4px;
  font-size: 11px;
}

.teal-ic { color: var(--accent2); }
.spin { animation: spin 0.9s linear infinite; }
@keyframes spin { to { transform: rotate(360deg); } }
</style>
