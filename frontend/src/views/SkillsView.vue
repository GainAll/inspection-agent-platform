<template>
  <div class="skills-page">
    <!-- 顶部筛选与操作栏 -->
    <section class="card toolbar">
      <div class="filter-bar">
        <input
          v-model="searchQuery"
          class="input search-input"
          placeholder="搜索技能名称"
        />
        <button
          v-for="cat in categories"
          :key="cat.key"
          type="button"
          class="cat-pill"
          :class="{ active: selectedCat === cat.key }"
          @click="selectedCat = cat.key"
        >
          {{ cat.label }}
        </button>
        <span class="stat-pill">已启用 {{ enabledCount }}/{{ skills.length }}</span>
      </div>

      <button type="button" class="btn btn-primary" @click="openCreateModal">
        <Plus :size="14" /> 新增本机技能
      </button>
    </section>

    <!-- 技能卡片网格（考题风格清晰卡片） -->
    <section class="skills-grid">
      <article
        v-for="s in filteredSkills"
        :key="s.id"
        class="card skill-card"
        :class="{ 'is-disabled': !s.enabled }"
      >
        <div class="skill-head">
          <div class="skill-left">
            <div class="ic-big" :style="iconBoxStyle(s.category)">
              <component :is="categoryIcon(s.category)" :size="16" />
            </div>
            <div class="skill-title-block">
              <h3 class="skill-name" :title="s.name">{{ s.name }}</h3>
              <div class="skill-key mono">{{ s.skillKey }}</div>
            </div>
          </div>

          <label class="switch" :title="s.enabled ? '停用技能' : '启用技能'">
            <input type="checkbox" :checked="s.enabled" @change="handleToggle(s)" />
            <span class="slider" />
          </label>
        </div>

        <p class="skill-desc" :title="s.description">{{ s.description }}</p>

        <div class="skill-tags">
          <span class="tag tag-blue">{{ categoryLabel(s.category) }}</span>
          <span class="tag tag-teal">{{ execTypeLabel(s.executionType) }}</span>
        </div>

        <!-- 内联调试结果（严格绿通过 / 红不通过） -->
        <div
          v-if="s.id && testResults[s.id]"
          class="test-box"
          :class="testResults[s.id].success ? 'is-pass' : 'is-fail'"
        >
          <div class="test-head">
            <span class="badge test-badge" :class="testResults[s.id].success ? 'badge-healthy' : 'badge-critical'">
              {{ testResults[s.id].success ? '通过' : '不通过' }}
            </span>
            <span class="test-val mono">{{ testResults[s.id].primaryValueText || '' }}</span>
            <span class="test-ms mono">{{ testResults[s.id].durationMs }}ms</span>
          </div>
          <div class="test-summary">{{ testResults[s.id].plainSummary }}</div>
        </div>

        <div class="skill-foot">
          <button
            type="button"
            class="use-link"
            :disabled="!s.enabled"
            @click="$emit('use-skill', s)"
          >
            <Play :size="12" /> 使用此技能
          </button>

          <div class="foot-btns">
            <button
              type="button"
              class="mini-act"
              :disabled="testingId === s.id"
              @click="handleTest(s)"
            >
              {{ testingId === s.id ? '调试中…' : '调试' }}
            </button>
            <button type="button" class="mini-act" @click="openEditModal(s)">
              <Pencil :size="11" /> 编辑
            </button>
            <button
              v-if="!s.builtin"
              type="button"
              class="mini-act is-del"
              title="删除"
              @click="handleDelete(s)"
            >
              <Trash2 :size="11" />
            </button>
          </div>
        </div>
      </article>
    </section>

    <!-- 新增 / 编辑弹窗 -->
    <div v-if="modalOpen" class="modal-mask" @click.self="modalOpen = false">
      <div class="card modal-dialog">
        <div class="modal-head">
          <h3>{{ editingId ? '编辑技能' : '新增本机技能' }}</h3>
          <button type="button" class="btn btn-ghost btn-sm" aria-label="关闭" @click="modalOpen = false">
            <X :size="16" />
          </button>
        </div>

        <div class="modal-body">
          <div class="form-row-2">
            <label class="field">
              <span>名称 *</span>
              <input v-model="form.name" class="input" placeholder="如：内存分页检查" />
            </label>
            <label class="field">
              <span>标识 (skillKey) *</span>
              <input v-model="form.skillKey" class="input mono" :disabled="!!editingId" placeholder="如：custom_vm_stat" />
            </label>
          </div>

          <div class="form-row-2">
            <label class="field">
              <span>执行方式</span>
              <select v-model="form.executionType" class="select" :disabled="!!editingId && form.builtin">
                <option v-if="form.builtin" value="BUILTIN_OSHI">内置采集</option>
                <option value="LOCAL_FILE">本地文件</option>
                <option value="READONLY_SHELL">只读命令</option>
                <option value="HTTP_GET">HTTP 探活</option>
              </select>
            </label>
            <label class="field">
              <span>分类</span>
              <select v-model="form.category" class="select">
                <option value="CUSTOM">自定义</option>
                <option value="FILE">本地文件</option>
                <option value="COMPUTE">CPU</option>
                <option value="MEMORY">内存</option>
                <option value="STORAGE">磁盘</option>
                <option value="NETWORK">网络</option>
                <option value="PROCESS">进程</option>
                <option value="SYSTEM">系统</option>
              </select>
            </label>
          </div>

          <label class="field">
            <span>简介 *</span>
            <input v-model="form.description" class="input" placeholder="一句话说明检查内容" />
          </label>

          <label v-if="form.executionType === 'READONLY_SHELL'" class="field">
            <span>只读命令</span>
            <input v-model="shellCmdHelper" class="input mono" placeholder="如：uptime / df -h / vm_stat" @input="syncHelperToJson" />
          </label>
          <label v-if="form.executionType === 'HTTP_GET'" class="field">
            <span>探活地址</span>
            <input v-model="httpUrlHelper" class="input mono" placeholder="http://127.0.0.1:8080/api/skills" @input="syncHelperToJson" />
          </label>

          <label class="field">
            <span>参数配置 (JSON)</span>
            <textarea v-model="form.configJson" class="textarea mono" rows="3" />
          </label>

          <label class="field">
            <span>解读提示</span>
            <input v-model="form.promptHint" class="input" placeholder="可选：说明异常判断标准" />
          </label>

          <p v-if="formError" class="error-text">{{ formError }}</p>
        </div>

        <div class="modal-foot">
          <button type="button" class="btn" @click="modalOpen = false">取消</button>
          <button type="button" class="btn btn-primary" :disabled="saving" @click="handleSave">
            {{ saving ? '保存中…' : '保存' }}
          </button>
        </div>
      </div>
    </div>
  </div>
</template>

<script setup lang="ts">
import { computed, onMounted, reactive, ref } from 'vue'
import {
  Activity,
  Cpu,
  FolderOpen,
  HardDrive,
  MemoryStick,
  Network,
  Pencil,
  Play,
  Plus,
  Server,
  Terminal,
  Trash2,
  X
} from 'lucide-vue-next'
import { api } from '../api/client'
import type { SkillDefinition, SkillExecutionResult } from '../types'

const emit = defineEmits<{
  (e: 'updated'): void
  (e: 'use-skill', skill: SkillDefinition): void
}>()

const skills = ref<SkillDefinition[]>([])
const searchQuery = ref('')
const selectedCat = ref('ALL')
const categories = [
  { key: 'ALL', label: '全部' },
  { key: 'FILE', label: '本地文件' },
  { key: 'COMPUTE', label: 'CPU' },
  { key: 'MEMORY', label: '内存' },
  { key: 'STORAGE', label: '磁盘' },
  { key: 'PROCESS', label: '进程' },
  { key: 'NETWORK', label: '网络' },
  { key: 'SYSTEM', label: '系统' }
]
const testingId = ref<number | null>(null)
const testResults = ref<Record<number, SkillExecutionResult>>({})

const filteredSkills = computed(() => {
  const q = searchQuery.value.trim().toLowerCase()
  return skills.value.filter((s) => {
    const matchCat = selectedCat.value === 'ALL' || s.category === selectedCat.value
    const matchQ =
      !q ||
      s.name.toLowerCase().includes(q) ||
      s.skillKey.toLowerCase().includes(q) ||
      s.description.toLowerCase().includes(q)
    return matchCat && matchQ
  })
})

const modalOpen = ref(false)
const editingId = ref<number | null>(null)
const saving = ref(false)
const formError = ref('')
const shellCmdHelper = ref('')
const httpUrlHelper = ref('')

const form = reactive<SkillDefinition>({
  skillKey: '',
  name: '',
  category: 'CUSTOM',
  description: '',
  executionType: 'READONLY_SHELL',
  configJson: '{"command":"vm_stat"}',
  promptHint: '',
  timeoutMs: 5000,
  enabled: true,
  builtin: false
})

const enabledCount = computed(() => skills.value.filter((s) => s.enabled).length)

function execTypeLabel(t: string) {
  if (t === 'BUILTIN_OSHI') return '本机采集'
  if (t === 'LOCAL_FILE') return '本地文件'
  if (t === 'LOG_ANALYZE') return '日志聚合'
  if (t === 'RAG_SOP') return 'SOP 检索'
  if (t === 'READONLY_SHELL') return '只读命令'
  if (t === 'HTTP_GET') return 'HTTP'
  return t
}

function categoryLabel(cat: string) {
  const map: Record<string, string> = {
    FILE: '本地文件',
    COMPUTE: 'CPU',
    MEMORY: '内存',
    STORAGE: '磁盘',
    PROCESS: '进程',
    NETWORK: '网络',
    SYSTEM: '系统',
    CUSTOM: '自定义'
  }
  return map[cat] || cat
}

function categoryIcon(cat: string) {
  const map: Record<string, any> = {
    FILE: FolderOpen,
    COMPUTE: Cpu,
    MEMORY: MemoryStick,
    STORAGE: HardDrive,
    PROCESS: Activity,
    NETWORK: Network,
    SYSTEM: Server,
    CUSTOM: Terminal
  }
  return map[cat] || Server
}

function iconBoxStyle(cat: string) {
  const colors: Record<string, string> = {
    FILE: '#0ea5e9',
    COMPUTE: '#3b82f6',
    MEMORY: '#a855f7',
    STORAGE: '#f59e0b',
    PROCESS: '#10b981',
    NETWORK: '#19c2a0',
    SYSTEM: '#6366f1',
    CUSTOM: '#64748b'
  }
  const c = colors[cat] || '#3b82f6'
  return { background: c + '22', color: c }
}

async function loadData() {
  skills.value = await api.listSkills()
}

async function handleToggle(s: SkillDefinition) {
  if (!s.id) return
  const updated = await api.toggleSkill(s.id)
  const idx = skills.value.findIndex((i) => i.id === s.id)
  if (idx >= 0) skills.value[idx] = updated
  emit('updated')
}

async function handleTest(s: SkillDefinition) {
  if (!s.id) return
  testingId.value = s.id
  try {
    testResults.value[s.id] = await api.testSkill(s.id)
  } finally {
    testingId.value = null
  }
}

function openCreateModal() {
  editingId.value = null
  formError.value = ''
  Object.assign(form, {
    skillKey: '',
    name: '',
    category: 'CUSTOM',
    description: '',
    executionType: 'READONLY_SHELL',
    configJson: '{"command":"df -h"}',
    promptHint: '',
    timeoutMs: 5000,
    enabled: true,
    builtin: false
  })
  shellCmdHelper.value = 'df -h'
  httpUrlHelper.value = 'http://127.0.0.1:8080/api/dashboard/snapshot'
  modalOpen.value = true
}

function openEditModal(s: SkillDefinition) {
  editingId.value = s.id ?? null
  formError.value = ''
  Object.assign(form, { ...s })
  try {
    const parsed = JSON.parse(s.configJson || '{}')
    shellCmdHelper.value = parsed.command || ''
    httpUrlHelper.value = parsed.url || ''
  } catch {
    shellCmdHelper.value = ''
    httpUrlHelper.value = ''
  }
  modalOpen.value = true
}

function syncHelperToJson() {
  if (form.executionType === 'READONLY_SHELL') {
    form.configJson = JSON.stringify({ command: shellCmdHelper.value })
  } else if (form.executionType === 'HTTP_GET') {
    form.configJson = JSON.stringify({ url: httpUrlHelper.value })
  }
}

async function handleSave() {
  formError.value = ''
  if (!form.name.trim() || !form.skillKey.trim() || !form.description.trim()) {
    formError.value = '请填写名称、标识与简介'
    return
  }
  saving.value = true
  try {
    if (editingId.value) {
      await api.updateSkill(editingId.value, { ...form })
    } else {
      await api.createSkill({ ...form })
    }
    modalOpen.value = false
    await loadData()
    emit('updated')
  } catch (e: any) {
    formError.value = e?.message || '保存失败'
  } finally {
    saving.value = false
  }
}

async function handleDelete(s: SkillDefinition) {
  if (!s.id || !confirm(`确认删除「${s.name}」吗？删除后无法恢复。`)) return
  await api.deleteSkill(s.id)
  await loadData()
  emit('updated')
}

onMounted(() => {
  loadData()
})
</script>

<style scoped>
.skills-page {
  display: flex;
  flex-direction: column;
  gap: 14px;
}

.toolbar {
  padding: 13px 16px;
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  flex-wrap: wrap;
}

.filter-bar {
  display: flex;
  align-items: center;
  gap: 7px;
  flex-wrap: wrap;
}

.search-input {
  width: 200px !important;
  padding: 5px 10px !important;
  font-size: 12.5px !important;
}

.cat-pill {
  font-size: 12px;
  padding: 4px 10px;
  border-radius: 999px;
  border: 1px solid var(--border);
  background: var(--panel2);
  color: var(--sub);
  cursor: pointer;
}

.cat-pill:hover,
.cat-pill.active {
  border-color: var(--accent2);
  color: var(--accent2);
  background: var(--accent2-soft);
}

.stat-pill {
  font-size: 12px;
  padding: 3px 9px;
  border-radius: 999px;
  background: var(--healthy-bg);
  color: var(--healthy);
}

.skills-grid {
  display: grid;
  grid-template-columns: repeat(auto-fill, minmax(238px, 1fr));
  gap: 12px;
}

.skill-card {
  padding: 14px 15px;
  display: flex;
  flex-direction: column;
  gap: 10px;
  transition: border-color 0.15s ease, transform 0.15s ease;
}

.skill-card:hover {
  border-color: var(--border-strong);
  transform: translateY(-2px);
}

.skill-left {
  display: flex;
  align-items: center;
  gap: 10px;
  min-width: 0;
}

.ic-big {
  width: 34px;
  height: 34px;
  border-radius: 9px;
  display: flex;
  align-items: center;
  justify-content: center;
  flex-shrink: 0;
}

.skill-title-block {
  min-width: 0;
}

.skill-tags {
  display: flex;
  gap: 6px;
  flex-wrap: wrap;
}

.skill-foot {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
  margin-top: auto;
  padding-top: 8px;
  border-top: 1px solid var(--border);
}

.use-link {
  display: inline-flex;
  align-items: center;
  gap: 5px;
  border: none;
  background: transparent;
  color: var(--accent2);
  font-size: 12px;
  font-weight: 600;
  cursor: pointer;
  padding: 0;
}

.use-link:hover:not(:disabled) {
  text-decoration: underline;
}

.use-link:disabled {
  opacity: 0.45;
  cursor: not-allowed;
}

.foot-btns {
  display: flex;
  align-items: center;
  gap: 6px;
}

.mini-act {
  display: inline-flex;
  align-items: center;
  gap: 3px;
  padding: 3px 8px;
  border-radius: 6px;
  border: 1px solid var(--border);
  background: var(--panel2);
  color: var(--sub);
  font-size: 11.5px;
  cursor: pointer;
}

.mini-act:hover:not(:disabled) {
  color: var(--text);
  border-color: var(--accent);
}

.mini-act.is-del:hover {
  color: var(--critical);
  border-color: var(--critical-border);
}

.skill-card.is-disabled {
  opacity: 0.62;
}

.skill-head {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: 10px;
}

.title-row {
  display: flex;
  align-items: center;
  gap: 7px;
  flex-wrap: wrap;
}

.skill-name {
  margin: 0;
  font-size: 14.5px;
  font-weight: 700;
}

.skill-key {
  font-size: 11px;
  color: var(--sub2);
  margin-top: 2px;
}

.skill-desc {
  margin: 0;
  font-size: 12.5px;
  color: var(--sub);
  line-height: 1.5;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.test-box {
  padding: 9px 11px;
  border-radius: 8px;
  font-size: 12px;
  border: 1px solid;
}

.test-box.is-pass {
  background: var(--healthy-bg);
  border-color: var(--healthy-border);
}

.test-box.is-fail {
  background: var(--critical-bg);
  border-color: var(--critical-border);
}

.test-head {
  display: flex;
  align-items: center;
  gap: 8px;
  margin-bottom: 4px;
}

.test-badge {
  padding: 1px 6px;
  font-size: 10.5px;
}

.test-val {
  font-weight: 600;
  color: var(--text);
}

.test-ms {
  margin-left: auto;
  font-size: 11px;
  color: var(--sub2);
}

.test-summary {
  line-height: 1.45;
  color: var(--text);
}

.raw-details {
  margin-top: 6px;
}

.raw-details summary {
  cursor: pointer;
  font-size: 11px;
  color: var(--sub);
}

.raw-details pre {
  margin: 5px 0 0;
  padding: 7px;
  background: var(--chrome);
  color: var(--text);
  border: 1px solid var(--border);
  border-radius: 6px;
  max-height: 140px;
  overflow: auto;
  font-size: 11px;
}

.skill-actions {
  display: flex;
  flex-wrap: wrap;
  gap: 7px;
  margin-top: auto;
  padding-top: 4px;
}

/* 开关 */
.switch {
  position: relative;
  display: inline-block;
  width: 36px;
  height: 20px;
  flex-shrink: 0;
}

.switch input { opacity: 0; width: 0; height: 0; }

.slider {
  position: absolute;
  inset: 0;
  background: var(--border-strong);
  border-radius: 999px;
  cursor: pointer;
  transition: 0.2s;
}

.slider::before {
  content: '';
  position: absolute;
  width: 14px;
  height: 14px;
  left: 3px;
  bottom: 3px;
  background: #fff;
  border-radius: 50%;
  transition: 0.2s;
}

.switch input:checked + .slider { background: var(--healthy); }
.switch input:checked + .slider::before { transform: translateX(16px); }

/* 弹窗 */
.modal-mask {
  position: fixed;
  inset: 0;
  background: rgba(15, 23, 42, 0.45);
  display: flex;
  align-items: center;
  justify-content: center;
  z-index: 60;
  padding: 16px;
}

.modal-dialog {
  width: 100%;
  max-width: 540px;
  padding: 18px 20px;
  display: flex;
  flex-direction: column;
  gap: 14px;
}

.modal-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
}

.modal-head h3 { margin: 0; font-size: 15.5px; }

.modal-body {
  display: flex;
  flex-direction: column;
  gap: 11px;
}

.form-row-2 {
  display: grid;
  grid-template-columns: 1fr 1fr;
  gap: 10px;
}

.field {
  display: flex;
  flex-direction: column;
  gap: 5px;
  font-size: 12px;
  font-weight: 600;
  color: var(--sub);
}

.error-text {
  margin: 0;
  font-size: 12px;
  color: var(--critical);
}

.modal-foot {
  display: flex;
  justify-content: flex-end;
  gap: 8px;
}
</style>
