<template>
  <div class="pdf-view">
    <!-- 顶部极简预览栏（对齐考题 ed-head） -->
    <header class="ed-head no-print">
      <div class="ed-left">
        <Eye :size="14" class="teal-ic" />
        <span class="ed-title">巡检报告 · 实时预览</span>
        <span class="ed-crumb">PDF</span>
      </div>

      <div class="ed-right">
        <select
          v-if="reports.length > 1"
          class="hist-select"
          :value="selectedReport?.id"
          title="切换历史报告"
          @change="onSelectChange"
        >
          <option v-for="r in reports" :key="r.id" :value="r.id">
            XJ{{ r.id }} · {{ formatShortTime(r.createdAt) }}
          </option>
        </select>

        <button
          v-if="selectedReport"
          type="button"
          class="dl-pdf-btn"
          :disabled="exporting"
          @click="handleDownloadPdf"
        >
          <Loader2 v-if="exporting" :size="13" class="spin" />
          <Download v-else :size="13" />
          <span>{{ exporting ? '生成中…' : '下载报告（PDF）' }}</span>
        </button>
      </div>
    </header>

    <!-- 纯净 PDF 实时预览区（与下载 PDF 100% 同源 HTML） -->
    <div class="preview-stage">
      <iframe
        v-if="selectedReport && previewHtml"
        class="pdf-frame"
        :srcdoc="previewHtml"
        title="本机服务器巡检报告实时预览"
      />

      <div v-else class="preview-empty">
        <FileCode2 :size="36" class="empty-ic" />
        <p class="empty-text">在右侧点击「巡检本机服务器」或发送指令<br />生成的 PDF 巡检报告将在此实时预览</p>
        <button
          type="button"
          class="btn btn-primary"
          @click="$emit('ask-agent', '巡检本机服务器，生成标准服务器指标报告', 'ONE_CLICK')"
        >
          立即巡检本机
        </button>
      </div>
    </div>
  </div>
</template>

<script setup lang="ts">
import { computed, onMounted, ref, watch } from 'vue'
import { Download, Eye, FileCode2, Loader2 } from 'lucide-vue-next'
import { api } from '../api/client'
import type { InspectionReport } from '../types'
import { buildStandardReportHtml, exportReportToPdf } from '../utils/reportDocBuilder'

const props = defineProps<{
  selectedReportId?: number | null
  refreshKey?: number
}>()

defineEmits<{
  (e: 'ask-agent', prompt: string, triggerType?: string): void
}>()

const reports = ref<InspectionReport[]>([])
const selectedReport = ref<InspectionReport | null>(null)
const exporting = ref(false)

const previewHtml = computed(() => {
  if (!selectedReport.value) return ''
  // Inject responsive preview override while keeping exported PDF exact 794px A4
  return buildStandardReportHtml(selectedReport.value).replace(
    '</head>',
    '<style>html,body{width:100%!important;max-width:794px!important;min-height:100%!important;padding:22px 24px!important;overflow-x:hidden!important;} .cards{grid-template-columns:repeat(3,minmax(0,1fr))!important;display:grid!important;} table{table-layout:auto!important;width:100%!important;}</style></head>'
  )
})

async function loadReports() {
  try {
    reports.value = await api.listReports()
    if (!reports.value.length) {
      selectedReport.value = null
      return
    }
    const targetId = props.selectedReportId || selectedReport.value?.id
    const hit = targetId ? reports.value.find((r) => r.id === targetId) : null
    selectedReport.value = hit || reports.value[0]
  } catch {
    selectedReport.value = null
  }
}

function onSelectChange(e: Event) {
  const id = Number((e.target as HTMLSelectElement).value)
  const hit = reports.value.find((r) => r.id === id)
  if (hit) selectedReport.value = hit
}

async function handleDownloadPdf() {
  if (!selectedReport.value || exporting.value) return
  exporting.value = true
  try {
    await exportReportToPdf(selectedReport.value)
  } finally {
    exporting.value = false
  }
}

function formatShortTime(ts?: string): string {
  if (!ts) return ''
  const cleaned = ts.replace('T', ' ')
  return cleaned.length >= 16 ? cleaned.slice(5, 16) : cleaned
}

watch(
  () => props.selectedReportId,
  (id) => {
    if (!id) return
    const hit = reports.value.find((r) => r.id === id)
    if (hit) selectedReport.value = hit
    else loadReports()
  }
)

watch(() => props.refreshKey, () => {
  loadReports()
})

onMounted(() => {
  loadReports()
})
</script>

<style scoped>
.pdf-view {
  display: flex;
  flex-direction: column;
  height: 100%;
  min-height: 0;
  background: var(--bg);
}

.ed-head {
  height: 40px;
  min-height: 40px;
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 10px;
  padding: 0 14px;
  border-bottom: 1px solid var(--border);
  background: var(--panel);
}

.ed-left {
  display: flex;
  align-items: center;
  gap: 7px;
  min-width: 0;
}

.ed-title {
  font-size: 12.5px;
  font-weight: 600;
  color: var(--text);
  white-space: nowrap;
}

.ed-crumb {
  font-size: 11px;
  color: var(--sub2);
  padding: 1px 6px;
  border-radius: 4px;
  background: var(--panel2);
  border: 1px solid var(--border);
}

.ed-right {
  display: flex;
  align-items: center;
  gap: 8px;
  min-width: 0;
}

.hist-select {
  max-width: 170px;
  height: 28px;
  padding: 0 8px;
  border-radius: 7px;
  border: 1px solid var(--border);
  background: var(--panel2);
  color: var(--sub);
  font-size: 12px;
  outline: none;
  white-space: nowrap;
}

.hist-select:focus {
  border-color: var(--accent2);
  color: var(--text);
}

.dl-pdf-btn {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  height: 28px;
  padding: 0 12px;
  border-radius: 7px;
  border: 1px solid rgba(25, 194, 160, 0.45);
  background: rgba(25, 194, 160, 0.14);
  color: var(--accent2);
  font-size: 12px;
  font-weight: 600;
  cursor: pointer;
  white-space: nowrap;
  transition: background 0.14s ease;
}

.dl-pdf-btn:hover:not(:disabled) {
  background: rgba(25, 194, 160, 0.24);
}

.dl-pdf-btn:disabled {
  opacity: 0.6;
  cursor: wait;
}

.preview-stage {
  flex: 1;
  min-height: 0;
  position: relative;
  display: flex;
  flex-direction: column;
  background: #ffffff;
}

.pdf-frame {
  width: 100%;
  height: 100%;
  border: none;
  background: #ffffff;
  display: block;
}

.preview-empty {
  flex: 1;
  display: flex;
  flex-direction: column;
  align-items: center;
  justify-content: center;
  gap: 12px;
  background: var(--bg);
  color: var(--sub);
  text-align: center;
  padding: 24px;
}

.empty-ic {
  color: var(--border-strong);
}

.empty-text {
  margin: 0;
  font-size: 13px;
  line-height: 1.7;
  color: var(--sub);
}

.teal-ic {
  color: var(--accent2);
}

.spin {
  animation: spin 0.9s linear infinite;
}

@keyframes spin {
  to {
    transform: rotate(360deg);
  }
}
</style>
