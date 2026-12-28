<template>
  <div class="tasks-page">
    <section class="card form-card">
      <div class="card-head">
        <h2 class="sec-title">
          <Clock :size="15" class="amber-ic" />
          <span>动态定时巡检编排（Cron 热更新 + 基线翻转告警）</span>
        </h2>
        <span class="sub-hint">失败自动退避重试 3 次 · 仅当健康状态由正常翻转为异常或恶化时触发告警</span>
      </div>

      <div class="form-grid">
        <input v-model="form.name" class="input" placeholder="任务名称，如：每小时本机健康巡检" />
        <select v-model="cronPreset" class="select" @change="applyPreset">
          <option value="0 30 8 * * ?">每天 08:30（0 30 8 * * ?）</option>
          <option value="0 0 * * * ?">每小时整点（0 0 * * * ?）</option>
          <option value="0 */30 * * * ?">每 30 分钟（0 */30 * * * ?）</option>
          <option value="CUSTOM">自定义 6 位 Cron</option>
        </select>
        <input v-model="form.cronExpr" class="input mono" placeholder="Cron，如：0 30 8 * * ?" />
        <input v-model="form.webhookUrl" class="input" placeholder="可选：飞书/企微 Webhook 告警地址" />
        <button type="button" class="btn btn-primary" :disabled="saving" @click="createTask">
          <Plus :size="14" /> {{ saving ? '创建中…' : '新增定时任务' }}
        </button>
      </div>
      <p v-if="errMsg" class="err-msg">{{ errMsg }}</p>
    </section>

    <section class="card table-card">
      <div v-if="!tasks.length" class="empty">暂无定时任务</div>
      <table v-else class="task-table">
        <thead>
          <tr>
            <th>任务名称</th>
            <th>Cron 表达式</th>
            <th>状态</th>
            <th>执行 / 告警</th>
            <th>上次结果</th>
            <th>操作</th>
          </tr>
        </thead>
        <tbody>
          <tr v-for="t in tasks" :key="t.id">
            <td><strong>{{ t.name }}</strong></td>
            <td class="mono">{{ t.cronExpr }}</td>
            <td>
              <button
                type="button"
                class="status-pill"
                :class="t.enabled ? 'is-on' : 'is-off'"
                @click="toggleTask(t)"
              >
                {{ t.enabled ? '已启用' : '已停用' }}
              </button>
            </td>
            <td class="mono">{{ t.runCount || 0 }} 次 / 告警 {{ t.alertCount || 0 }}</td>
            <td class="summary-cell" :title="t.lastSummary || ''">
              {{ t.lastSummary || '尚未执行' }}
              <button
                v-if="t.lastReportId"
                type="button"
                class="link-btn"
                @click="$emit('view-report', t.lastReportId)"
              >
                查看报告 #{{ t.lastReportId }}
              </button>
            </td>
            <td>
              <div class="row-acts">
                <button
                  type="button"
                  class="mini-btn is-run"
                  :disabled="runningId === t.id"
                  @click="runNow(t)"
                >
                  <Play :size="11" /> {{ runningId === t.id ? '巡检中…' : '立即执行' }}
                </button>
                <button type="button" class="mini-btn is-del" @click="removeTask(t)">
                  <Trash2 :size="11" />
                </button>
              </div>
            </td>
          </tr>
        </tbody>
      </table>
    </section>
  </div>
</template>

<script setup lang="ts">
import { onMounted, reactive, ref } from 'vue'
import { Clock, Play, Plus, Trash2 } from 'lucide-vue-next'
import { api } from '../api/client'
import type { ScheduledTaskItem } from '../types'

const emit = defineEmits<{ (e: 'view-report', id: number): void }>()

const tasks = ref<ScheduledTaskItem[]>([])
const cronPreset = ref('0 30 8 * * ?')
const saving = ref(false)
const runningId = ref<number | null>(null)
const errMsg = ref('')

const form = reactive<ScheduledTaskItem>({
  name: '',
  cronExpr: '0 30 8 * * ?',
  webhookUrl: '',
  enabled: true,
  maxRetries: 3
})

function applyPreset() {
  if (cronPreset.value !== 'CUSTOM') {
    form.cronExpr = cronPreset.value
  }
}

async function loadTasks() {
  tasks.value = await api.listScheduledTasks()
}

async function createTask() {
  errMsg.value = ''
  if (!form.name.trim() || !form.cronExpr.trim()) {
    errMsg.value = '请填写任务名称与有效 Cron 表达式'
    return
  }
  saving.value = true
  try {
    await api.createScheduledTask({ ...form })
    form.name = ''
    form.webhookUrl = ''
    await loadTasks()
  } catch (e: any) {
    errMsg.value = e?.message || '创建失败'
  } finally {
    saving.value = false
  }
}

async function toggleTask(t: ScheduledTaskItem) {
  if (!t.id) return
  await api.toggleScheduledTask(t.id)
  await loadTasks()
}

async function runNow(t: ScheduledTaskItem) {
  if (!t.id) return
  runningId.value = t.id
  try {
    await api.runScheduledTaskNow(t.id)
    await loadTasks()
  } finally {
    runningId.value = null
  }
}

async function removeTask(t: ScheduledTaskItem) {
  if (!t.id || !confirm(`确定删除定时任务「${t.name}」吗？`)) return
  await api.deleteScheduledTask(t.id)
  await loadTasks()
}

onMounted(() => loadTasks())
</script>

<style scoped>
.tasks-page {
  display: flex;
  flex-direction: column;
  gap: 14px;
}

.form-card,
.table-card {
  padding: 15px 16px;
}

.card-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 10px;
  flex-wrap: wrap;
  margin-bottom: 12px;
}

.sec-title {
  margin: 0;
  font-size: 15px;
  font-weight: 700;
  display: flex;
  align-items: center;
  gap: 7px;
}

.sub-hint {
  font-size: 12px;
  color: var(--sub2);
}

.form-grid {
  display: grid;
  grid-template-columns: 1.2fr 1.2fr 1fr 1.3fr auto;
  gap: 8px;
}

@media (max-width: 1020px) {
  .form-grid {
    grid-template-columns: 1fr 1fr;
  }
}

.err-msg {
  margin: 8px 0 0;
  font-size: 12px;
  color: var(--critical);
}

.task-table {
  width: 100%;
  border-collapse: collapse;
  font-size: 12.5px;
}

.task-table th,
.task-table td {
  text-align: left;
  padding: 10px 8px;
  border-bottom: 1px solid var(--border);
  vertical-align: middle;
}

.task-table th {
  color: var(--sub2);
  font-weight: 600;
  font-size: 11.5px;
}

.summary-cell {
  max-width: 280px;
  color: var(--sub);
}

.status-pill {
  padding: 2px 9px;
  border-radius: 999px;
  font-size: 11px;
  font-weight: 600;
  cursor: pointer;
  border: 1px solid;
}

.status-pill.is-on {
  color: var(--healthy);
  background: var(--healthy-bg);
  border-color: var(--healthy-border);
}

.status-pill.is-off {
  color: var(--sub2);
  background: var(--panel2);
  border-color: var(--border);
}

.row-acts {
  display: flex;
  gap: 6px;
}

.mini-btn {
  display: inline-flex;
  align-items: center;
  gap: 4px;
  padding: 4px 8px;
  border-radius: 6px;
  border: 1px solid var(--border);
  background: var(--panel2);
  color: var(--text);
  font-size: 11.5px;
  cursor: pointer;
}

.mini-btn.is-run {
  color: var(--accent2);
  border-color: var(--accent2-soft);
}

.mini-btn.is-del:hover {
  color: var(--critical);
  border-color: var(--critical-border);
}

.link-btn {
  margin-left: 6px;
  border: none;
  background: transparent;
  color: var(--accent2);
  font-size: 11.5px;
  cursor: pointer;
}

.empty {
  text-align: center;
  padding: 28px;
  color: var(--sub2);
}

.amber-ic {
  color: var(--attention);
}
</style>
