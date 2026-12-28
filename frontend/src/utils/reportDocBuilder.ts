import html2canvas from 'html2canvas'
import { jsPDF } from 'jspdf'
import type { InspectionReport, ReportFinding, ReportRecommendation } from '../types'

function safeParseJson<T>(raw: string | undefined | null, fallback: T): T {
  if (!raw || !raw.trim()) return fallback
  try {
    return JSON.parse(raw) as T
  } catch {
    return fallback
  }
}

function escapeHtml(text: string | number | null | undefined): string {
  const s = String(text ?? '')
  return s
    .replace(/&/g, '&amp;')
    .replace(/</g, '&lt;')
    .replace(/>/g, '&gt;')
    .replace(/"/g, '&quot;')
    .replace(/'/g, '&#39;')
}

export function isFindingPassed(f: ReportFinding): boolean {
  return f.level === 'HEALTHY'
}

export function getFindingReportStatus(finding: ReportFinding): {
  type: 'ok' | 'warn' | 'bad'
  label: string
} {
  if (finding.level === 'HEALTHY') {
    return { type: 'ok', label: '正常' }
  }
  const badge = (finding.statusBadge || '').trim()
  const isGenericBinary =
    !badge || badge === '不通过' || badge === '通过' || badge === '建议关注' || badge === '需立即处理'

  if (finding.level === 'ATTENTION') {
    if (!isGenericBinary) return { type: 'warn', label: badge }
    if (finding.skillKey === 'host_memory_inspect') return { type: 'warn', label: '内存偏高' }
    if (finding.skillKey === 'host_disk_inspect') return { type: 'warn', label: '空间偏紧' }
    if (finding.skillKey === 'host_cpu_inspect') return { type: 'warn', label: '偏高' }
    if (finding.skillKey === 'host_cpu_load') return { type: 'warn', label: '负载偏高' }
    if (finding.skillKey === 'host_swap_inspect') return { type: 'warn', label: 'Swap 偏高' }
    return { type: 'warn', label: '偏高' }
  }

  if (!isGenericBinary) return { type: 'bad', label: badge }
  if (finding.skillKey === 'host_memory_inspect') return { type: 'bad', label: '内存高占用' }
  if (finding.skillKey === 'host_disk_inspect') return { type: 'bad', label: '磁盘空间告急' }
  if (finding.skillKey === 'host_cpu_inspect') return { type: 'bad', label: 'CPU 高占用' }
  if (finding.skillKey === 'host_network_inspect') return { type: 'bad', label: '网络不可达' }
  if (finding.level === 'ERROR') return { type: 'bad', label: '采集异常' }
  return { type: 'bad', label: '异常' }
}

export function parseReportFindings(report: InspectionReport): ReportFinding[] {
  const list = safeParseJson<ReportFinding[]>(report.findingsJson, [])
  if (!Array.isArray(list)) return []
  return [...list].sort((a, b) => (a.priority ?? 99) - (b.priority ?? 99))
}

export function parseReportRecommendations(report: InspectionReport): ReportRecommendation[] {
  const list = safeParseJson<ReportRecommendation[]>(report.recommendationsJson, [])
  if (!Array.isArray(list)) return []
  const order: Record<ReportRecommendation['priority'], number> = {
    HIGH: 0,
    MEDIUM: 1,
    LOW: 2
  }
  return [...list].sort((a, b) => (order[a.priority] ?? 9) - (order[b.priority] ?? 9))
}

export function formatReportTime(iso?: string): string {
  if (!iso) return '-'
  const d = new Date(iso)
  if (Number.isNaN(d.getTime())) {
    return iso.replace('T', ' ').slice(0, 16)
  }
  const pad = (n: number) => String(n).padStart(2, '0')
  return `${d.getFullYear()}-${pad(d.getMonth() + 1)}-${pad(d.getDate())} ${pad(d.getHours())}:${pad(d.getMinutes())}`
}

function formatFileDate(iso?: string): string {
  const d = iso ? new Date(iso) : new Date()
  const safeDate = Number.isNaN(d.getTime()) ? new Date() : d
  const pad = (n: number) => String(n).padStart(2, '0')
  return `${safeDate.getFullYear()}${pad(safeDate.getMonth() + 1)}${pad(safeDate.getDate())}`
}

export function formatRecommendationText(rec: ReportRecommendation): string {
  const title = (rec.title || '').trim()
  const action = (rec.action || '').trim()
  if (title && action) {
    if (action.startsWith(title)) return action
    return `${title}：${action}`
  }
  return action || title || rec.reason || ''
}

export function buildStandardReportHtml(report: InspectionReport): string {
  const findings = parseReportFindings(report)
  const okFindings = findings.filter((f) => getFindingReportStatus(f).type === 'ok')
  const warnFindings = findings.filter((f) => getFindingReportStatus(f).type === 'warn')
  const badFindings = findings.filter((f) => getFindingReportStatus(f).type === 'bad')
  const anomalyFindings = [...badFindings, ...warnFindings]
  const recommendations = parseReportRecommendations(report)

  const totalCount = findings.length
  const okCount = okFindings.length
  const warnCount = warnFindings.length
  const badCount = badFindings.length
  const anomCount = anomalyFindings.length
  const isOverallNormal = totalCount > 0 ? anomCount === 0 : report.healthLevel === 'HEALTHY'

  const timeStr = formatReportTime(report.createdAt)
  const modelStr = report.modelUsed?.trim() || 'AI-Bot 规则引擎'
  const hostLine = report.osInfo?.trim()
    ? `主机 ${report.hostName || '本机'} · ${report.osInfo.trim()}`
    : `主机 ${report.hostName || '本机'}`
  const summaryLine = isOverallNormal
    ? `本次共巡检 ${totalCount} 项服务器核心指标，各项运行正常。`
    : `本次共巡检 ${totalCount} 项服务器指标，检出异常 ${anomCount} 项（严重 ${badCount} 项 · 预警 ${warnCount} 项），其余正常。`

  const tableRowsHtml = totalCount
    ? findings
        .map((f) => {
          const st = getFindingReportStatus(f)
          const badgeHtml =
            st.type === 'ok'
              ? `<span class="st-badge st-ok">✓ ${escapeHtml(st.label)}</span>`
              : st.type === 'warn'
                ? `<span class="st-badge st-warn">⚠ ${escapeHtml(st.label)}</span>`
                : `<span class="st-badge st-bad">✕ ${escapeHtml(st.label)}</span>`
          const explain = f.plainVerdict?.trim() || (st.type === 'ok' ? '指标处于正常范围' : '指标超出正常阈值')
          return `
            <tr>
              <td class="col-name">${escapeHtml(f.dimension || f.skillKey)}</td>
              <td class="col-val">${escapeHtml(f.primaryValue || '-')}</td>
              <td class="col-desc">${escapeHtml(explain)}</td>
              <td class="col-status">${badgeHtml}</td>
            </tr>`
        })
        .join('')
    : `
      <tr>
        <td colspan="4" class="empty-cell">暂无服务器指标采集数据</td>
      </tr>`

  const anomalyBlockHtml =
    anomCount > 0
      ? `
        <div class="anom-box">
          <div class="anom-title">巡检异常清单（${anomCount} 项）</div>
          <ul class="anom-list">
            ${anomalyFindings
              .map((f) => {
                const st = getFindingReportStatus(f)
                const desc = f.plainVerdict?.trim() || '超出正常范围'
                return `
                  <li class="anom-item">
                    <span class="anom-dot ${st.type === 'warn' ? 'is-warn' : 'is-bad'}"></span>
                    <span><strong>[服务器] ${escapeHtml(f.dimension || f.skillKey)}</strong>：${escapeHtml(f.primaryValue || '-')}（${escapeHtml(st.label)}）— ${escapeHtml(desc)}</span>
                  </li>`
              })
              .join('')}
          </ul>
        </div>`
      : `<div class="ok-banner">✓ 各项服务器指标均在阈值内，未检出异常。</div>`

  const recItems = recommendations.map(formatRecommendationText).filter(Boolean)
  const recBlockHtml = recItems.length
    ? recItems.length === 1
      ? `<p class="rec-line">${escapeHtml(recItems[0])}</p>`
      : `<ol class="rec-list">${recItems.map((line) => `<li>${escapeHtml(line)}</li>`).join('')}</ol>`
    : `<p class="rec-line">各项服务器指标运行平稳，建议继续保持周期巡视。</p>`

  const verdictBadgeHtml = isOverallNormal
    ? `<span class="verdict-tag verdict-ok">正常</span>`
    : `<span class="verdict-tag verdict-fail">异常</span>`

  const verdictTail = isOverallNormal ? '无需立即处置。' : '需关注并及时处置闭环。'

  const verdictDesc = isOverallNormal
    ? `各项巡检指标均在阈值范围内，本机运行平稳，建议继续保持周期巡视并关注趋势变化。`
    : `本次巡检共检出异常 ${anomCount} 项（严重 ${badCount} 项 · 预警 ${warnCount} 项），请按「四、处理建议」核查并复检确认；其余 ${okCount} 项指标运行平稳。`

  return `<!DOCTYPE html>
<html lang="zh-CN">
<head>
  <meta charset="UTF-8" />
  <title>AI-Bot 本机服务器巡检报告 #XJ${escapeHtml(report.id)}</title>
  <style>
    * { box-sizing: border-box; }
    html, body {
      margin: 0;
      padding: 0;
      background: #ffffff;
      color: #1f2937;
      font-family: "PingFang SC", "Microsoft YaHei", "Segoe UI", system-ui, -apple-system, sans-serif;
      font-size: 13px;
      line-height: 1.6;
      -webkit-font-smoothing: antialiased;
    }
    body {
      width: 794px;
      padding: 36px 42px 40px;
    }
    .doc-header {
      padding-bottom: 14px;
      border-bottom: 2px solid #0f766e;
      margin-bottom: 18px;
    }
    .doc-title {
      margin: 0;
      font-size: 21px;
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
    .sec {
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
    .ov-grid {
      display: grid;
      grid-template-columns: repeat(3, 1fr);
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
      margin-bottom: 3px;
    }
    .ov-value {
      font-size: 13.5px;
      font-weight: 700;
      color: #111827;
    }
    .ov-value.is-teal { color: #0f766e; }
    .ov-value.is-ok { color: #059669; }
    .ov-value.is-fail { color: #dc2626; }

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

    .sub-heading {
      font-size: 12.5px;
      font-weight: 700;
      color: #0f766e;
      margin: 0 0 7px;
    }
    table.metrics-table {
      width: 100%;
      border-collapse: collapse;
      table-layout: fixed;
    }
    table.metrics-table th {
      background: #f0fdfa;
      color: #0f766e;
      font-weight: 700;
      font-size: 12px;
      text-align: left;
      padding: 8px 10px;
      border: 1px solid #ccfbf1;
    }
    table.metrics-table td {
      padding: 8px 10px;
      border: 1px solid #e5e7eb;
      font-size: 12px;
      color: #1f2937;
      vertical-align: middle;
      word-break: break-word;
    }
    table.metrics-table tr:nth-child(even) td {
      background: #fcfdfd;
    }
    .col-name { width: 22%; font-weight: 600; color: #111827; }
    .col-val {
      width: 21%;
      font-family: "Cascadia Code", ui-monospace, SFMono-Regular, Menlo, Consolas, monospace;
      font-weight: 600;
      color: #0f172a;
    }
    .col-desc { width: 42%; color: #374151; }
    .col-status { width: 15%; text-align: center; }
    .th-status { text-align: center !important; }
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
    .st-ok {
      background: #ecfdf5;
      color: #059669;
      border: 1px solid #a7f3d0;
    }
    .st-warn {
      background: #fffbeb;
      color: #d97706;
      border: 1px solid #fde68a;
    }
    .st-bad {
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
    .anom-item:first-child { margin-top: 0; }
    .anom-dot {
      width: 6px;
      height: 6px;
      border-radius: 50%;
      background: #dc2626;
      margin-top: 6px;
      flex-shrink: 0;
    }
    .anom-dot.is-warn { background: #d97706; }
    .anom-dot.is-bad { background: #dc2626; }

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
    .rec-list li:first-child { margin-top: 0; }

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
      grid-template-columns: repeat(4, 1fr);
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
      color: #0f766e;
    }
    .stat-num.is-ok { color: #059669; }
    .stat-num.is-warn { color: #d97706; }
    .stat-num.is-fail { color: #dc2626; }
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
  </style>
</head>
<body>
  <header class="doc-header">
    <h1 class="doc-title">AI-Bot 本机服务器巡检报告</h1>
    <div class="doc-meta">报告编号：XJ${escapeHtml(report.id)} ｜ 生成时间：${escapeHtml(timeStr)} ｜ 引擎：${escapeHtml(modelStr)}</div>
  </header>

  <section class="sec">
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
        <div class="ov-label">状态</div>
        <div class="ov-value is-teal">已生成</div>
      </div>
    </div>
  </section>

  <section class="sec">
    <h2 class="sec-title">二、检查对象</h2>
    <div class="target-card">
      <div class="target-host">${escapeHtml(hostLine)}</div>
      <p class="target-summary">${escapeHtml(summaryLine)}</p>
    </div>
  </section>

  <section class="sec">
    <h2 class="sec-title">三、服务器指标与异常项</h2>
    <div class="sub-heading">服务器指标</div>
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
        ${tableRowsHtml}
      </tbody>
    </table>
    ${anomalyBlockHtml}
  </section>

  <section class="sec">
    <h2 class="sec-title">四、处理建议</h2>
    <div class="rec-note">
      ${recBlockHtml}
    </div>
  </section>

  <div class="sec">
    <h2 class="sec-title">五、巡检结论</h2>
    <div class="concl">
      <div class="verdict-row">
        <span>综合本次巡检各项指标与异常清单，巡检结果评定为</span>
        ${verdictBadgeHtml}
        <span>${verdictTail}</span>
      </div>
      <p class="verdict-sub">${escapeHtml(verdictDesc)}</p>
      <div class="stat-grid">
        <div class="stat-box">
          <div class="stat-num">${totalCount}</div>
          <div class="stat-label">巡检指标总数</div>
        </div>
        <div class="stat-box">
          <div class="stat-num is-ok">${okCount}</div>
          <div class="stat-label">正常</div>
        </div>
        <div class="stat-box">
          <div class="stat-num is-warn">${warnCount}</div>
          <div class="stat-label">预警</div>
        </div>
        <div class="stat-box">
          <div class="stat-num is-fail">${badCount}</div>
          <div class="stat-label">异常</div>
        </div>
      </div>
      <div class="signoff">
        <span>执行引擎：${escapeHtml(modelStr)}</span>
        <span>审核：本机智能巡检</span>
        <span>日期：${escapeHtml(timeStr)}</span>
      </div>
    </div>
  </div>
</body>
</html>`
}

function downloadHtmlFallback(html: string, baseName: string) {
  const blob = new Blob([html], { type: 'text/html;charset=utf-8' })
  const url = URL.createObjectURL(blob)
  const link = document.createElement('a')
  link.href = url
  link.download = `${baseName}.html`
  document.body.appendChild(link)
  link.click()
  document.body.removeChild(link)
  setTimeout(() => URL.revokeObjectURL(url), 1000)
}

export async function exportReportToPdf(report: InspectionReport): Promise<void> {
  const html = buildStandardReportHtml(report)
  const dateStr = formatFileDate(report.createdAt)
  const baseName = `本机服务器巡检报告_${dateStr}_#${report.id}`

  const iframe = document.createElement('iframe')
  iframe.setAttribute('aria-hidden', 'true')
  iframe.style.position = 'fixed'
  iframe.style.left = '-10000px'
  iframe.style.top = '0'
  iframe.style.width = '794px'
  iframe.style.height = '1200px'
  iframe.style.border = '0'
  iframe.style.background = '#ffffff'
  iframe.style.pointerEvents = 'none'
  document.body.appendChild(iframe)

  try {
    const idoc = iframe.contentDocument
    if (!idoc) {
      throw new Error('Unable to access iframe document')
    }

    idoc.open()
    idoc.write(html)
    idoc.close()

    // Wait for fonts and layout settle
    if (idoc.fonts && idoc.fonts.ready) {
      await idoc.fonts.ready.catch(() => {})
    }
    await new Promise<void>((resolve) => {
      requestAnimationFrame(() => setTimeout(resolve, 120))
    })

    // Smart pagination guard: prevent Section 5 (.concl and its section header) from splitting across A4 page boundary
    const pageWidthPx = 794
    const pageHeightPx = Math.floor((pageWidthPx * 297) / 210) // ~1122px
    const conclEl = idoc.querySelector('.concl') as HTMLElement | null
    const conclBlock = (conclEl?.closest('.sec') as HTMLElement | null) || conclEl
    if (conclBlock) {
      const top = conclBlock.offsetTop
      const height = conclBlock.offsetHeight
      const startPage = Math.floor(top / pageHeightPx)
      const endPage = Math.floor((top + height - 1) / pageHeightPx)
      if (endPage > startPage && height < pageHeightPx) {
        const pushPx = (startPage + 1) * pageHeightPx - top + 30
        const spacer = idoc.createElement('div')
        spacer.style.height = `${pushPx}px`
        conclBlock.parentNode?.insertBefore(spacer, conclBlock)
      }
    }

    const totalHeight = Math.max(idoc.body.scrollHeight, idoc.documentElement.scrollHeight)
    iframe.style.height = `${totalHeight + 40}px`

    await new Promise<void>((resolve) => {
      requestAnimationFrame(() => setTimeout(resolve, 60))
    })

    const canvas = await html2canvas(idoc.body, {
      scale: 2,
      backgroundColor: '#ffffff',
      useCORS: true,
      logging: false,
      width: pageWidthPx,
      windowWidth: pageWidthPx
    })

    const pdf = new jsPDF('p', 'mm', 'a4')
    const pdfWidthMm = 210
    const pdfHeightMm = 297
    const imgWidthPx = canvas.width
    const imgHeightPx = canvas.height
    const pageCanvasHeightPx = Math.floor((imgWidthPx * pdfHeightMm) / pdfWidthMm)

    let offsetY = 0
    let pageIndex = 0
    while (offsetY < imgHeightPx) {
      const sliceHeightPx = Math.min(pageCanvasHeightPx, imgHeightPx - offsetY)
      // Skip insignificant trailing blank sliver
      if (pageIndex > 0 && sliceHeightPx < 16) break

      const sliceCanvas = document.createElement('canvas')
      sliceCanvas.width = imgWidthPx
      sliceCanvas.height = sliceHeightPx
      const ctx = sliceCanvas.getContext('2d')
      if (!ctx) throw new Error('Canvas 2D context unavailable')

      ctx.fillStyle = '#ffffff'
      ctx.fillRect(0, 0, imgWidthPx, sliceHeightPx)
      ctx.drawImage(canvas, 0, offsetY, imgWidthPx, sliceHeightPx, 0, 0, imgWidthPx, sliceHeightPx)

      const imgData = sliceCanvas.toDataURL('image/png')
      const sliceHeightMm = (sliceHeightPx / imgWidthPx) * pdfWidthMm

      if (pageIndex > 0) {
        pdf.addPage()
      }
      pdf.addImage(imgData, 'PNG', 0, 0, pdfWidthMm, sliceHeightMm, undefined, 'FAST')

      offsetY += pageCanvasHeightPx
      pageIndex += 1
    }

    pdf.save(`${baseName}.pdf`)
  } catch (err) {
    console.warn('PDF 导出失败，已回退为 HTML 下载:', err)
    downloadHtmlFallback(html, baseName)
  } finally {
    if (iframe.parentNode) {
      iframe.parentNode.removeChild(iframe)
    }
  }
}
