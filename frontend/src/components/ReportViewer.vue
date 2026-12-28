<template>
  <div class="report-viewer">
    <!-- Top Compact Action Bar -->
    <div class="viewer-bar no-print">
      <div class="bar-left">
        <span class="bar-title">{{ report.title || 'AI-Bot 本机服务器巡检报告' }}</span>
        <span v-if="comparison?.hasPrevious" class="cmp-pill" :class="comparisonToneClass">
          {{ comparisonLabel }}
        </span>
      </div>

      <div class="bar-actions">
        <button
          type="button"
          class="btn btn-primary btn-sm"
          :disabled="exportingPdf"
          @click="handleExportPdf"
        >
          <Loader2 v-if="exportingPdf" :size="14" class="spin" />
          <FileDown v-else :size="14" />
          <span>{{ exportingPdf ? '生成中…' : '下载 PDF' }}</span>
        </button>

        <a
          class="btn btn-sm md-link"
          :href="api.exportReportUrl(report.id)"
          :download="`inspection-report-${report.id}.md`"
        >
          <Download :size="14" />
          <span>导出 Markdown</span>
        </a>

        <button
          v-if="showDeleteButton"
          type="button"
          class="btn btn-sm btn-danger icon-only-btn"
          title="删除报告"
          aria-label="删除报告"
          @click="emit('delete', report.id)"
        >
          <Trash2 :size="14" />
        </button>
      </div>
    </div>

    <!-- White-Paper A4 Standardized 5-Section Report Sheet -->
    <article class="paper-sheet">
      <header class="doc-header">
        <h1 class="doc-title">AI-Bot 本机服务器巡检报告</h1>
        <div class="doc-meta">
          报告编号：XJ{{ report.id }} ｜ 生成时间：{{ formattedTime }} ｜ 引擎：{{ modelDisplay }}
        </div>
      </header>

      <!-- 一、巡检概况 -->
      <section class="doc-sec">
        <h2 class="sec-title">一、巡检概况</h2>
        <div class="ov-grid">
          <div class="ov-card">
            <div class="ov-label">生成方式</div>
            <div class="ov-value">AI-Bot 自动</div>
          </div>
          <div class="ov-card">
            <div class="ov-label">数据来源</div>
            <div class="ov-value">本机实时采集</div>
          </div>
          <div class="ov-card">
            <div class="ov-label">巡检结果</div>
            <div class="ov-value" :class="isOverallNormal ? 'is-ok' : 'is-fail'">
              {{ isOverallNormal ? '正常' : '异常' }}
            </div>
          </div>
        </div>
      </section>

      <!-- 二、检查对象 -->
      <section class="doc-sec">
        <h2 class="sec-title">二、检查对象</h2>
        <div class="target-card">
          <div class="target-host">{{ hostLine }}</div>
          <p class="target-summary">{{ summaryLine }}</p>
        </div>
      </section>

      <!-- 三、服务器指标与异常项 -->
      <section class="doc-sec">
        <h2 class="sec-title">三、服务器指标与异常项</h2>
        <div class="sub-heading">服务器指标</div>
        <div class="table-wrap">
          <table class="metrics-table">
            <thead>
              <tr>
                <th class="col-name">指标</th>
                <th class="col-val">采集值</th>
                <th class="col-desc">说明</th>
                <th class="col-status th-status">状态</th>
              </tr>
            </thead>
            <tbody>
              <tr v-for="(item, idx) in findings" :key="`${item.skillKey}-${idx}`">
                <td class="col-name">{{ item.dimension || item.skillKey }}</td>
                <td class="col-val">{{ item.primaryValue || '-' }}</td>
                <td class="col-desc">
                  {{ item.plainVerdict || (isFindingPassed(item) ? '指标处于正常范围' : '指标超出正常阈值') }}
                </td>
                <td class="col-status">
                  <span class="st-badge" :class="isFindingPassed(item) ? 'st-pass' : 'st-fail'">
                    {{ isFindingPassed(item) ? '✓ 通过' : '✕ 不通过' }}
                  </span>
                </td>
              </tr>
              <tr v-if="!findings.length">
                <td colspan="4" class="empty-cell">暂无服务器指标采集数据</td>
              </tr>
            </tbody>
          </table>
        </div>

        <div v-if="failedFindings.length" class="anom-box">
          <div class="anom-title">巡检异常清单（{{ failedFindings.length }} 项不通过）</div>
          <ul class="anom-list">
            <li v-for="(item, idx) in failedFindings" :key="`fail-${item.skillKey}-${idx}`" class="anom-item">
              <span class="anom-dot" />
              <span>
                <strong>{{ item.dimension || item.skillKey }}</strong>（{{ item.primaryValue || '-' }}）：{{
                  item.plainVerdict || '超出正常范围'
                }}
              </span>
            </li>
          </ul>
        </div>
        <div v-else class="ok-banner">✓ 各项服务器指标均在正常范围内，未检出异常。</div>
      </section>

      <!-- 四、处理建议 -->
      <section class="doc-sec">
        <h2 class="sec-title">四、处理建议</h2>
        <div class="rec-note">
          <ol v-if="recommendationLines.length > 1" class="rec-list">
            <li v-for="(line, idx) in recommendationLines" :key="idx">{{ line }}</li>
          </ol>
          <p v-else class="rec-line">
            {{ recommendationLines[0] || '各项服务器指标运行平稳，建议保持例行巡检。' }}
          </p>
        </div>
      </section>

      <!-- 五、巡检结论 -->
      <section class="doc-sec">
        <h2 class="sec-title">五、巡检结论</h2>
        <div class="concl">
          <div class="verdict-row">
            <span>综合本次服务器指标检查结果，巡检评定为</span>
            <span class="verdict-tag" :class="isOverallNormal ? 'verdict-ok' : 'verdict-fail'">
              {{ isOverallNormal ? '正常' : '异常' }}
            </span>
          </div>
          <p class="verdict-sub">{{ verdictSummary }}</p>

          <div class="stat-grid">
            <div class="stat-box">
              <div class="stat-num">{{ findings.length }}</div>
              <div class="stat-label">巡检指标总数</div>
            </div>
            <div class="stat-box">
              <div class="stat-num is-ok">{{ passedFindings.length }}</div>
              <div class="stat-label">通过</div>
            </div>
            <div class="stat-box">
              <div class="stat-num is-fail">{{ failedFindings.length }}</div>
              <div class="stat-label">不通过</div>
            </div>
          </div>

          <div class="signoff">
            <span>执行引擎：{{ modelDisplay }}</span>
            <span>审核：本机智能巡检</span>
            <span>日期：{{ formattedTime }}</span>
          </div>
        </div>
      </section>
    </article>

    <!-- Single Collapsed Raw JSON Details -->
    <details class="raw-details no-print">
      <summary class="raw-summary">
        <ChevronRight :size="14" class="raw-arrow" />
        <FileCode2 :size="14" />
        <span>查看原始采集数据（JSON）</span>
      </summary>
      <div class="raw-body">
        <pre class="raw-json mono">{{ formattedRawMetrics }}</pre>
      </div>
    </details>
  </div>
</template>

<script setup lang="ts">
import { computed, getCurrentInstance, ref } from 'vue'
import { ChevronRight, Download, FileCode2, FileDown, Loader2, Trash2 } from 'lucide-vue-next'
import { api } from '../api/client'
import type { InspectionReport, ReportComparison } from '../types'
import {
  exportReportToPdf,
  formatRecommendationText,
  formatReportTime,
  isFindingPassed,
  parseReportFindings,
  parseReportRecommendations
} from '../utils/reportDocBuilder'

const props = withDefaults(
  defineProps<{
    report: InspectionReport
    comparison?: ReportComparison | null
    deletable?: boolean
  }>(),
  {
    comparison: null,
    deletable: false
  }
)

const emit = defineEmits<{
  delete: [id: number]
}>()

const instance = getCurrentInstance()
const showDeleteButton = computed(() => {
  if (props.deletable) return true
  const vnodeProps = instance?.vnode.props
  return Boolean(vnodeProps && 'onDelete' in vnodeProps)
})

const exportingPdf = ref(false)

const findings = computed(() => parseReportFindings(props.report))
const passedFindings = computed(() => findings.value.filter(isFindingPassed))
const failedFindings = computed(() => findings.value.filter((f) => !isFindingPassed(f)))

const isOverallNormal = computed(() =>
  findings.value.length > 0 ? failedFindings.value.length === 0 : props.report.healthLevel === 'HEALTHY'
)

const formattedTime = computed(() => formatReportTime(props.report.createdAt))
const modelDisplay = computed(() => props.report.modelUsed?.trim() || 'AI-Bot 规则引擎')

const hostLine = computed(() => {
  const host = props.report.hostName?.trim() || '本机'
  const os = props.report.osInfo?.trim()
  return os ? `主机 ${host} · ${os}` : `主机 ${host}`
})

const summaryLine = computed(() => {
  if (props.report.tldrSummary?.trim()) return props.report.tldrSummary.trim()
  return isOverallNormal.value
    ? `本次共核查 ${findings.value.length} 项服务器核心指标，各项运行正常。`
    : `本次共核查 ${findings.value.length} 项服务器核心指标，发现 ${failedFindings.value.length} 项异常需关注。`
})

const recommendationLines = computed(() =>
  parseReportRecommendations(props.report)
    .map(formatRecommendationText)
    .filter(Boolean)
)

const verdictSummary = computed(() =>
  isOverallNormal.value
    ? `本次核查的 ${findings.value.length} 项服务器指标全部通过，系统整体运行稳定。`
    : `本次核查共发现 ${failedFindings.value.length} 项服务器指标不通过，请结合处理建议及时核查。`
)

const comparisonLabel = computed(() => {
  const delta = props.comparison?.scoreDelta ?? 0
  if (delta === 0) return '较上次：持平'
  return delta > 0 ? `较上次：+${delta}分` : `较上次：${delta}分`
})

const comparisonToneClass = computed(() => {
  const delta = props.comparison?.scoreDelta ?? 0
  if (delta > 0) return 'cmp-up'
  if (delta < 0) return 'cmp-down'
  return 'cmp-flat'
})

const formattedRawMetrics = computed(() => {
  const raw = props.report.rawMetricsJson
  if (!raw || !raw.trim()) return '{}'
  try {
    return JSON.stringify(JSON.parse(raw), null, 2)
  } catch {
    return raw
  }
})

async function handleExportPdf() {
  if (exportingPdf.value) return
  exportingPdf.value = true
  try {
    await exportReportToPdf(props.report)
  } finally {
    exportingPdf.value = false
  }
}
</script>

<style scoped>
.report-viewer {
  display: flex;
  flex-direction: column;
  gap: 14px;
}

/* Top Compact Action Bar */
.viewer-bar {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  flex-wrap: wrap;
  padding: 10px 14px;
  background: var(--panel);
  border: 1px solid var(--border);
  border-radius: var(--radius-md);
}

.bar-left {
  display: flex;
  align-items: center;
  gap: 9px;
  min-width: 0;
  flex: 1;
  flex-wrap: wrap;
}

.bar-title {
  font-size: 14px;
  font-weight: 700;
  color: var(--text-primary);
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.cmp-pill {
  font-size: 11.5px;
  font-weight: 600;
  padding: 2px 8px;
  border-radius: 999px;
  white-space: nowrap;
}

.cmp-up {
  background: var(--healthy-bg);
  color: var(--healthy);
  border: 1px solid var(--healthy-border);
}

.cmp-down {
  background: var(--critical-bg);
  color: var(--critical);
  border: 1px solid var(--critical-border);
}

.cmp-flat {
  background: var(--panel2);
  color: var(--text-secondary);
  border: 1px solid var(--border);
}

.bar-actions {
  display: flex;
  align-items: center;
  gap: 8px;
  flex-wrap: wrap;
}

.md-link {
  text-decoration: none;
}

.icon-only-btn {
  padding: 5px 8px;
}

/* White-Paper A4 Standardized Sheet (Always crisp white in both dark and light IDE themes) */
.paper-sheet {
  width: 100%;
  max-width: 820px;
  margin: 0 auto;
  background: #ffffff;
  color: #1f2937;
  border: 1px solid #d1d5db;
  border-radius: 10px;
  padding: 30px 34px 32px;
  box-shadow: 0 8px 24px rgba(0, 0, 0, 0.16);
  line-height: 1.6;
}

.doc-header {
  padding-bottom: 13px;
  border-bottom: 2px solid #0f766e;
  margin-bottom: 18px;
}

.doc-title {
  margin: 0;
  font-size: 20px;
  font-weight: 700;
  color: #0f766e;
  letter-spacing: 0.02em;
  line-height: 1.3;
}

.doc-meta {
  margin-top: 6px;
  font-size: 11.5px;
  color: #6b7280;
}

.doc-sec {
  margin-top: 18px;
}

.sec-title {
  margin: 0 0 10px;
  font-size: 14px;
  font-weight: 700;
  color: #0f766e;
  border-left: 3.5px solid #0f766e;
  padding-left: 9px;
  line-height: 1.3;
}

/* Section 1: Overview */
.ov-grid {
  display: grid;
  grid-template-columns: repeat(3, minmax(0, 1fr));
  gap: 10px;
}

.ov-card {
  background: #f8fafc;
  border: 1px solid #e2e8f0;
  border-radius: 6px;
  padding: 10px 12px;
}

.ov-label {
  font-size: 11px;
  color: #64748b;
  margin-bottom: 2px;
}

.ov-value {
  font-size: 13.5px;
  font-weight: 700;
  color: #111827;
}

.ov-value.is-ok {
  color: #059669;
}

.ov-value.is-fail {
  color: #dc2626;
}

/* Section 2: Target */
.target-card {
  background: #f8fafc;
  border: 1px solid #e2e8f0;
  border-radius: 6px;
  padding: 10px 13px;
}

.target-host {
  font-size: 12.5px;
  font-weight: 600;
  color: #111827;
}

.target-summary {
  margin: 4px 0 0;
  font-size: 12.5px;
  color: #374151;
}

/* Section 3: Server Metrics & Anomalies */
.sub-heading {
  font-size: 12.5px;
  font-weight: 700;
  color: #0f766e;
  margin: 0 0 7px;
}

.table-wrap {
  width: 100%;
  overflow-x: auto;
}

.metrics-table {
  width: 100%;
  border-collapse: collapse;
  min-width: 520px;
}

.metrics-table th {
  background: #f0fdfa;
  color: #0f766e;
  font-weight: 700;
  font-size: 12px;
  text-align: left;
  padding: 8px 10px;
  border: 1px solid #ccfbf1;
}

.metrics-table td {
  padding: 8px 10px;
  border: 1px solid #e5e7eb;
  font-size: 12px;
  color: #1f2937;
  vertical-align: middle;
}

.metrics-table tbody tr:nth-child(even) td {
  background: #fcfdfd;
}

.col-name {
  width: 22%;
  font-weight: 600;
  color: #111827;
}

.col-val {
  width: 21%;
  font-family: "Cascadia Code", ui-monospace, SFMono-Regular, Menlo, Consolas, monospace;
  font-weight: 600;
  color: #0f172a;
}

.col-desc {
  width: 42%;
  color: #374151;
}

.col-status {
  width: 15%;
  text-align: center;
}

.th-status {
  text-align: center !important;
}

.empty-cell {
  text-align: center;
  color: #6b7280;
  padding: 14px;
}

.st-badge {
  display: inline-block;
  padding: 2px 8px;
  border-radius: 999px;
  font-size: 11px;
  font-weight: 700;
  line-height: 1.4;
  white-space: nowrap;
}

.st-pass {
  background: #ecfdf5;
  color: #059669;
  border: 1px solid #a7f3d0;
}

.st-fail {
  background: #fef2f2;
  color: #dc2626;
  border: 1px solid #fecaca;
}

.ok-banner {
  margin-top: 10px;
  padding: 8px 12px;
  background: #f0fdf4;
  border: 1px solid #bbf7d0;
  border-radius: 6px;
  color: #15803d;
  font-size: 12px;
  font-weight: 600;
}

.anom-box {
  margin-top: 10px;
  padding: 10px 12px;
  background: #fef2f2;
  border: 1px solid #fecaca;
  border-radius: 6px;
}

.anom-title {
  font-size: 12px;
  font-weight: 700;
  color: #b91c1c;
  margin-bottom: 6px;
}

.anom-list {
  margin: 0;
  padding: 0;
  list-style: none;
}

.anom-item {
  display: flex;
  align-items: flex-start;
  gap: 7px;
  font-size: 12px;
  color: #7f1d1d;
  margin-top: 4px;
  line-height: 1.5;
}

.anom-item:first-child {
  margin-top: 0;
}

.anom-dot {
  width: 6px;
  height: 6px;
  border-radius: 50%;
  background: #dc2626;
  margin-top: 6px;
  flex-shrink: 0;
}

/* Section 4: Recommendations */
.rec-note {
  background: #fffbeb;
  border: 1px solid #fde68a;
  border-left: 3.5px solid #d97706;
  border-radius: 6px;
  padding: 10px 14px;
  color: #78350f;
  font-size: 12.5px;
}

.rec-line {
  margin: 0;
  line-height: 1.6;
}

.rec-list {
  margin: 0;
  padding-left: 18px;
}

.rec-list li {
  margin-top: 4px;
  line-height: 1.55;
}

.rec-list li:first-child {
  margin-top: 0;
}

/* Section 5: Conclusion */
.concl {
  border: 1px solid #d1d5db;
  border-radius: 8px;
  padding: 14px 16px;
  background: #ffffff;
}

.verdict-row {
  font-size: 13px;
  font-weight: 600;
  color: #111827;
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 6px;
}

.verdict-tag {
  display: inline-block;
  padding: 1px 9px;
  border-radius: 999px;
  font-size: 12px;
  font-weight: 700;
}

.verdict-ok {
  background: #ecfdf5;
  color: #059669;
  border: 1px solid #a7f3d0;
}

.verdict-fail {
  background: #fef2f2;
  color: #dc2626;
  border: 1px solid #fecaca;
}

.verdict-sub {
  margin: 5px 0 12px;
  font-size: 12px;
  color: #4b5563;
}

.stat-grid {
  display: grid;
  grid-template-columns: repeat(3, minmax(0, 1fr));
  gap: 10px;
  margin-bottom: 12px;
}

.stat-box {
  background: #f8fafc;
  border: 1px solid #e2e8f0;
  border-radius: 6px;
  padding: 9px 10px;
  text-align: center;
}

.stat-num {
  font-size: 19px;
  font-weight: 800;
  line-height: 1.2;
  color: #111827;
}

.stat-num.is-ok {
  color: #059669;
}

.stat-num.is-fail {
  color: #dc2626;
}

.stat-label {
  margin-top: 2px;
  font-size: 11px;
  color: #64748b;
}

.signoff {
  padding-top: 10px;
  border-top: 1px dashed #e5e7eb;
  display: flex;
  justify-content: space-between;
  flex-wrap: wrap;
  gap: 8px;
  font-size: 11.5px;
  color: #6b7280;
}

/* Collapsed Raw JSON Panel */
.raw-details {
  max-width: 820px;
  width: 100%;
  margin: 0 auto;
  background: var(--panel);
  border: 1px solid var(--border);
  border-radius: var(--radius-md);
  overflow: hidden;
}

.raw-summary {
  list-style: none;
  display: flex;
  align-items: center;
  gap: 7px;
  padding: 10px 14px;
  font-size: 12.5px;
  font-weight: 500;
  color: var(--text-secondary);
  cursor: pointer;
  user-select: none;
}

.raw-summary::-webkit-details-marker {
  display: none;
}

.raw-summary:hover {
  color: var(--text-primary);
}

.raw-arrow {
  transition: transform 0.16s ease;
}

.raw-details[open] .raw-arrow {
  transform: rotate(90deg);
}

.raw-body {
  padding: 0 14px 14px;
  border-top: 1px solid var(--border);
}

.raw-json {
  margin: 12px 0 0;
  padding: 12px;
  background: var(--chrome);
  border: 1px solid var(--border);
  border-radius: var(--radius-sm);
  color: var(--text-secondary);
  font-size: 11.5px;
  line-height: 1.5;
  max-height: 320px;
  overflow: auto;
  white-space: pre-wrap;
  word-break: break-all;
}

.spin {
  animation: spin 0.9s linear infinite;
}

@keyframes spin {
  to {
    transform: rotate(360deg);
  }
}

@media (max-width: 640px) {
  .paper-sheet {
    padding: 20px 18px;
  }
  .ov-grid,
  .stat-grid {
    grid-template-columns: 1fr;
  }
}
</style>
