<template>
  <div class="dashboard">
    <!-- 主机状态栏 -->
    <section class="card hero-banner">
      <div class="hero-left">
        <div class="host-title-row">
          <span class="pulse-dot" />
          <h2 class="host-name">{{ snapshot?.hostName || '本机节点' }}</h2>
        </div>
        <p class="host-meta">
          <span>{{ snapshot?.osInfo || '获取中…' }}</span>
          <span>·</span>
          <span>{{ snapshot?.cpuModel || '-' }} ({{ snapshot?.logicalCores ?? '-' }} 核)</span>
          <span>·</span>
          <span>运行 {{ snapshot?.uptimeFormatted || '-' }}</span>
        </p>
      </div>

      <div class="hero-actions">
        <button type="button" class="btn" :disabled="loading" @click="loadOverview">
          <RefreshCw :size="14" :class="{ spin: loading }" />
          <span>刷新</span>
        </button>
        <button type="button" class="btn btn-primary" @click="emitFullCheckup">
          <Sparkles :size="14" />
          <span>巡检本机</span>
        </button>
      </div>
    </section>

    <!-- 4 项核心指标卡 -->
    <section class="metrics-grid">
      <article class="card metric-card" :class="{ 'is-fail': !cpuPassed }">
        <div class="metric-head">
          <div class="metric-title-wrap">
            <Cpu :size="15" class="icon-blue" />
            <span class="metric-title">CPU</span>
          </div>
          <span class="badge" :class="cpuPassed ? 'badge-healthy' : 'badge-critical'">
            {{ cpuPassed ? '通过' : '不通过' }}
          </span>
        </div>

        <div class="metric-big">
          {{ snapshot ? snapshot.cpuUsagePercent.toFixed(1) : '--' }}<small>%</small>
        </div>

        <div class="progress-track">
          <div
            class="progress-fill"
            :class="cpuPassed ? 'fill-pass' : 'fill-fail'"
            :style="{ width: clampPct(snapshot?.cpuUsagePercent) + '%' }"
          />
        </div>

        <div class="metric-foot">
          <span class="foot-detail">1m 负载 {{ snapshot?.loadAvg1m ?? '-' }} · {{ snapshot?.logicalCores ?? '-' }} 核</span>
          <button type="button" class="ask-link" @click="$emit('ask-agent', '检查本机 CPU 占用率、负载与高占用进程', 'QUICK_CHECK')">
            排查
          </button>
        </div>
      </article>

      <article class="card metric-card" :class="{ 'is-fail': !memPassed }">
        <div class="metric-head">
          <div class="metric-title-wrap">
            <MemoryStick :size="15" class="icon-purple" />
            <span class="metric-title">内存</span>
          </div>
          <span class="badge" :class="memPassed ? 'badge-healthy' : 'badge-critical'">
            {{ memPassed ? '通过' : '不通过' }}
          </span>
        </div>

        <div class="metric-big">
          {{ snapshot ? snapshot.memoryUsagePercent.toFixed(1) : '--' }}<small>%</small>
        </div>

        <div class="progress-track">
          <div
            class="progress-fill"
            :class="memPassed ? 'fill-pass' : 'fill-fail'"
            :style="{ width: clampPct(snapshot?.memoryUsagePercent) + '%' }"
          />
        </div>

        <div class="metric-foot">
          <span class="foot-detail">{{ snapshot?.memoryUsedGb ?? '-' }} / {{ snapshot?.memoryTotalGb ?? '-' }} GB</span>
          <button type="button" class="ask-link" @click="$emit('ask-agent', '检查本机内存使用率与主要消耗进程', 'QUICK_CHECK')">
            排查
          </button>
        </div>
      </article>

      <article class="card metric-card" :class="{ 'is-fail': !diskPassed }">
        <div class="metric-head">
          <div class="metric-title-wrap">
            <HardDrive :size="15" class="icon-amber" />
            <span class="metric-title">磁盘</span>
          </div>
          <span class="badge" :class="diskPassed ? 'badge-healthy' : 'badge-critical'">
            {{ diskPassed ? '通过' : '不通过' }}
          </span>
        </div>

        <div class="metric-big">
          {{ snapshot ? snapshot.diskUsagePercent.toFixed(1) : '--' }}<small>%</small>
        </div>

        <div class="progress-track">
          <div
            class="progress-fill"
            :class="diskPassed ? 'fill-pass' : 'fill-fail'"
            :style="{ width: clampPct(snapshot?.diskUsagePercent) + '%' }"
          />
        </div>

        <div class="metric-foot">
          <span class="foot-detail">剩余 {{ snapshot?.diskFreeGb ?? '-' }} / {{ snapshot?.diskTotalGb ?? '-' }} GB</span>
          <button type="button" class="ask-link" @click="$emit('ask-agent', '检查本机磁盘空间占用与风险', 'QUICK_CHECK')">
            排查
          </button>
        </div>
      </article>

      <article class="card metric-card" :class="{ 'is-fail': !netPassed }">
        <div class="metric-head">
          <div class="metric-title-wrap">
            <Network :size="15" class="icon-emerald" />
            <span class="metric-title">网络与进程</span>
          </div>
          <span class="badge" :class="netPassed ? 'badge-healthy' : 'badge-critical'">
            {{ netPassed ? '通过' : '不通过' }}
          </span>
        </div>

        <div class="metric-big">
          {{ snapshot?.processCount ?? '--' }}<small> 进程</small>
        </div>

        <div class="progress-track">
          <div
            class="progress-fill"
            :class="netPassed ? 'fill-pass' : 'fill-fail'"
            :style="{ width: netPassed ? '100%' : '18%' }"
          />
        </div>

        <div class="metric-foot">
          <span class="foot-detail mono">
            ↓{{ snapshot?.netRxKbps ?? 0 }} / ↑{{ snapshot?.netTxKbps ?? 0 }} KB/s · {{ snapshot?.activeIp || '-' }}
          </span>
          <button type="button" class="ask-link" @click="$emit('ask-agent', '检查本机网络接口、流量与活跃进程', 'QUICK_CHECK')">
            排查
          </button>
        </div>
      </article>
    </section>

    <!-- 下方两栏：最近巡检结论 + 高占用进程 Top 5 -->
    <section class="lower-grid">
      <div class="card panel">
        <div class="panel-head">
          <h3 class="panel-title">最近巡检结论</h3>
          <button
            v-if="latestReport"
            type="button"
            class="btn btn-sm"
            @click="$emit('view-report', latestReport.id)"
          >
            查看报告 <ArrowRight :size="13" />
          </button>
        </div>

        <div v-if="latestReport" class="verdict-body">
          <div class="verdict-head">
            <span class="badge" :class="latestFailedCount > 0 ? 'badge-critical' : 'badge-healthy'">
              {{ latestFailedCount > 0 ? `${latestFailedCount} 项不通过` : '全部通过' }}
            </span>
            <span class="verdict-time">{{ latestReport.createdAt }}</span>
          </div>

          <p class="tldr-text">{{ latestReport.tldrSummary }}</p>

          <div v-if="latestFindings.length" class="finding-pills">
            <div
              v-for="f in latestFindings"
              :key="f.skillKey"
              class="finding-chip"
              :class="f.level === 'HEALTHY' ? 'is-pass' : 'is-fail'"
            >
              <span class="chip-dim">{{ f.dimension }}</span>
              <span class="chip-val mono">{{ f.primaryValue }}</span>
              <span class="badge chip-badge" :class="f.level === 'HEALTHY' ? 'badge-healthy' : 'badge-critical'">
                {{ f.level === 'HEALTHY' ? '通过' : '不通过' }}
              </span>
            </div>
          </div>
        </div>

        <div v-else class="empty-box">
          <p class="empty-title">暂无巡检报告</p>
          <button type="button" class="btn btn-primary btn-sm" @click="emitFullCheckup">巡检本机</button>
        </div>
      </div>

      <div class="card panel">
        <div class="panel-head">
          <h3 class="panel-title">高占用进程 Top 5</h3>
          <button
            type="button"
            class="btn btn-sm btn-ghost"
            @click="$emit('ask-agent', '分析本机当前占用资源最高的进程', 'QUICK_CHECK')"
          >
            排查
          </button>
        </div>

        <div class="table-scroll">
          <table class="proc-table">
            <thead>
              <tr>
                <th>进程</th>
                <th class="num">PID</th>
                <th class="num">内存 (MB)</th>
                <th class="num">CPU %</th>
              </tr>
            </thead>
            <tbody>
              <tr v-for="p in snapshot?.topProcesses || []" :key="p.pid">
                <td class="proc-name" :title="p.name">{{ p.name }}</td>
                <td class="num mono muted">{{ p.pid }}</td>
                <td class="num mono strong">{{ p.memoryMb.toFixed(1) }}</td>
                <td class="num mono">{{ p.cpuPercent.toFixed(1) }}%</td>
              </tr>
              <tr v-if="!snapshot?.topProcesses?.length">
                <td colspan="4" class="empty-row">采集进程中…</td>
              </tr>
            </tbody>
          </table>
        </div>
      </div>
    </section>
  </div>
</template>

<script setup lang="ts">
import { computed, onMounted, ref, watch } from 'vue'
import {
  ArrowRight,
  Cpu,
  HardDrive,
  MemoryStick,
  Network,
  RefreshCw,
  Sparkles
} from 'lucide-vue-next'
import { api } from '../api/client'
import type { DashboardOverview, ReportFinding } from '../types'

const props = defineProps<{ refreshKey?: number }>()
const emit = defineEmits<{
  (e: 'ask-agent', prompt: string, triggerType?: string): void
  (e: 'view-report', reportId: number): void
}>()

const overview = ref<DashboardOverview | null>(null)
const loading = ref(false)

const snapshot = computed(() => overview.value?.snapshot ?? null)
const latestReport = computed(() => overview.value?.latestReport ?? null)

const latestFindings = computed<ReportFinding[]>(() => {
  if (!latestReport.value?.findingsJson) return []
  try {
    return JSON.parse(latestReport.value.findingsJson)
  } catch {
    return []
  }
})

const latestFailedCount = computed(() => {
  if (!latestReport.value) return 0
  if (!latestFindings.value.length) {
    return latestReport.value.healthLevel === 'HEALTHY' ? 0 : 1
  }
  return latestFindings.value.filter((f) => f.level !== 'HEALTHY').length
})

const cpuPassed = computed(() => (snapshot.value?.cpuUsagePercent ?? 0) <= 70)
const memPassed = computed(() => (snapshot.value?.memoryUsagePercent ?? 0) <= 75)
const diskPassed = computed(() => (snapshot.value?.diskUsagePercent ?? 0) <= 78)
const netPassed = computed(() => (snapshot.value ? Boolean(snapshot.value.activeIp) : true))

function clampPct(v?: number) {
  return Math.max(2, Math.min(100, v ?? 0))
}

function emitFullCheckup() {
  emit('ask-agent', '检查本机 CPU、内存、磁盘、网络与进程，生成巡检报告', 'ONE_CLICK')
}

async function loadOverview() {
  loading.value = true
  try {
    overview.value = await api.getDashboardOverview()
  } catch (e) {
    console.error('加载中控台失败', e)
  } finally {
    loading.value = false
  }
}

watch(
  () => props.refreshKey,
  () => {
    loadOverview()
  }
)

onMounted(() => {
  loadOverview()
})
</script>

<style scoped>
.dashboard {
  display: flex;
  flex-direction: column;
  gap: 16px;
}

.hero-banner {
  padding: 16px 20px;
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 16px;
  flex-wrap: wrap;
}

.host-title-row {
  display: flex;
  align-items: center;
  gap: 9px;
}

.pulse-dot {
  width: 8px;
  height: 8px;
  border-radius: 50%;
  background: var(--healthy);
  box-shadow: 0 0 0 4px rgba(16, 185, 129, 0.16);
}

.host-name {
  margin: 0;
  font-size: 17px;
  font-weight: 700;
}

.host-meta {
  margin: 5px 0 0;
  display: flex;
  flex-wrap: wrap;
  gap: 7px;
  font-size: 12.5px;
  color: var(--sub);
}

.hero-actions {
  display: flex;
  align-items: center;
  gap: 8px;
}

.metrics-grid {
  display: grid;
  grid-template-columns: repeat(auto-fit, minmax(220px, 1fr));
  gap: 14px;
}

.metric-card {
  padding: 15px 16px;
  display: flex;
  flex-direction: column;
  gap: 11px;
}

.metric-card.is-fail {
  border-color: var(--critical-border);
}

.metric-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
}

.metric-title-wrap {
  display: flex;
  align-items: center;
  gap: 7px;
  font-size: 13px;
  font-weight: 600;
  color: var(--sub);
}

.icon-blue { color: #3b82f6; }
.icon-purple { color: #a855f7; }
.icon-amber { color: #f59e0b; }
.icon-emerald { color: #10b981; }

.metric-big {
  font-size: 26px;
  font-weight: 700;
  letter-spacing: -0.02em;
  line-height: 1.1;
}

.metric-big small {
  font-size: 13px;
  font-weight: 500;
  color: var(--sub2);
}

.progress-track {
  height: 6px;
  border-radius: 999px;
  background: var(--bg-subtle);
  overflow: hidden;
}

.progress-fill {
  height: 100%;
  border-radius: 999px;
  transition: width 0.35s ease;
}

.fill-pass { background: var(--healthy); }
.fill-fail { background: var(--critical); }

.metric-foot {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
  padding-top: 8px;
  border-top: 1px solid var(--border);
}

.foot-detail {
  font-size: 11.5px;
  color: var(--sub);
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.ask-link {
  border: none;
  background: transparent;
  color: var(--accent);
  font-size: 12px;
  font-weight: 600;
  cursor: pointer;
  padding: 2px 6px;
  border-radius: 5px;
  flex-shrink: 0;
}

.ask-link:hover {
  background: var(--accent-soft);
}

.lower-grid {
  display: grid;
  grid-template-columns: repeat(auto-fit, minmax(320px, 1fr));
  gap: 16px;
}

.panel {
  padding: 16px 18px;
  display: flex;
  flex-direction: column;
  gap: 14px;
}

.panel-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
}

.panel-title {
  margin: 0;
  font-size: 14.5px;
  font-weight: 700;
}

.verdict-body {
  display: flex;
  flex-direction: column;
  gap: 10px;
}

.verdict-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
}

.verdict-time {
  font-size: 11.5px;
  color: var(--sub2);
}

.tldr-text {
  margin: 0;
  font-size: 13.5px;
  line-height: 1.6;
  color: var(--text);
}

.finding-pills {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: 8px;
}

.finding-chip {
  display: flex;
  align-items: center;
  gap: 7px;
  padding: 7px 10px;
  border-radius: 8px;
  font-size: 12px;
  border: 1px solid var(--border);
  background: var(--panel2);
}

.finding-chip.is-fail {
  border-color: var(--critical-border);
  background: var(--critical-bg);
}

.chip-dim {
  font-weight: 600;
  color: var(--text);
}

.chip-val {
  font-size: 11.5px;
  color: var(--sub);
  margin-left: auto;
}

.chip-badge {
  padding: 1px 6px;
  font-size: 10.5px;
}

.empty-box {
  padding: 28px 12px;
  text-align: center;
  display: flex;
  flex-direction: column;
  align-items: center;
  gap: 10px;
}

.empty-title {
  margin: 0;
  font-size: 13px;
  color: var(--sub);
}

.table-scroll {
  width: 100%;
  overflow-x: auto;
}

.proc-table {
  width: 100%;
  border-collapse: collapse;
  font-size: 12.5px;
}

.proc-table th {
  text-align: left;
  font-size: 11.5px;
  font-weight: 600;
  color: var(--sub2);
  padding: 7px 6px;
  border-bottom: 1px solid var(--border);
}

.proc-table td {
  padding: 9px 6px;
  border-bottom: 1px solid var(--border);
}

.proc-name {
  max-width: 180px;
  white-space: nowrap;
  overflow: hidden;
  text-overflow: ellipsis;
  font-weight: 500;
}

.num { text-align: right !important; }
.muted { color: var(--sub2); }
.strong { font-weight: 600; color: var(--text); }
.empty-row { text-align: center; color: var(--sub2); padding: 24px 0 !important; }

.spin { animation: spin 0.9s linear infinite; }
@keyframes spin { to { transform: rotate(360deg); } }
</style>
