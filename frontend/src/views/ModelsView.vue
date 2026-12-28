<template>
  <div class="models-page">
    <section class="card toolbar">
      <div class="tb-left">
        <h3 class="toolbar-title">模型管理</h3>
        <span v-if="syncMessage" class="sync-msg" :class="syncOk ? 'is-ok' : 'is-err'">{{ syncMessage }}</span>
      </div>
      <div class="tb-actions">
        <button type="button" class="btn" :disabled="syncingOllama" @click="handleSyncOllama">
          <RefreshCw :size="13" :class="{ spin: syncingOllama }" />
          <span>{{ syncingOllama ? '扫描中…' : '扫描本机 Ollama' }}</span>
        </button>
        <button type="button" class="btn btn-primary" @click="openCreateModal">
          <Plus :size="14" /> 新增模型
        </button>
      </div>
    </section>

    <section class="models-grid">
      <article
        v-for="m in models"
        :key="m.id"
        class="card model-card"
        :class="{ 'is-default': m.isDefault }"
      >
        <div class="model-head">
          <div class="ic-big" :style="providerIconStyle(m.provider)">
            <component :is="providerIcon(m.provider)" :size="16" />
          </div>
          <div class="model-title-block">
            <div class="name-row">
              <h3 class="model-name" :title="m.name">{{ m.name }}</h3>
              <span v-if="m.isDefault" class="badge badge-healthy">默认</span>
            </div>
            <div class="model-meta mono">{{ m.modelName }}</div>
          </div>
        </div>

        <p class="model-desc">{{ m.description || m.baseUrl || 'OpenAI 兼容推理模型' }}</p>

        <div class="model-tags">
          <span class="tag tag-blue">{{ m.provider }}</span>
          <span class="badge key-badge" :class="keyBadgeClass(m)">{{ keyStatusLabel(m) }}</span>
          <span class="tag">T {{ m.temperature }}</span>
          <span class="tag">{{ m.maxTokens }} tok</span>
        </div>

        <!-- 连通性测试结果 -->
        <div
          v-if="m.id && testStatus[m.id]"
          class="test-banner"
          :class="testStatus[m.id].ok ? 'is-ok' : 'is-err'"
        >
          <span class="badge test-badge" :class="testStatus[m.id].ok ? 'badge-healthy' : 'badge-critical'">
            {{ testStatus[m.id].ok ? '通过' : '不通过' }}
          </span>
          <span class="mono">{{ testStatus[m.id].latencyMs }}ms</span>
          <span class="test-msg">{{ testStatus[m.id].message }}</span>
        </div>

        <div class="model-foot">
          <button
            v-if="!m.isDefault"
            type="button"
            class="use-link"
            @click="handleSetDefault(m)"
          >
            <Check :size="12" /> 设为默认
          </button>
          <span v-else class="default-hint">当前使用中</span>

          <div class="foot-btns">
            <button
              type="button"
              class="mini-act"
              :disabled="testingId === m.id"
              @click="handleTest(m)"
            >
              <Zap :size="11" /> {{ testingId === m.id ? '测试中…' : '测试' }}
            </button>
            <button type="button" class="mini-act" @click="openEditModal(m)">
              <Pencil :size="11" /> 编辑
            </button>
            <button
              v-if="m.provider !== 'BUILTIN_RULE'"
              type="button"
              class="mini-act is-del"
              title="删除"
              @click="handleDelete(m)"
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
          <h3>{{ editingId ? '编辑模型' : '新增模型' }}</h3>
          <button type="button" class="btn btn-ghost btn-sm" aria-label="关闭" @click="modalOpen = false">
            <X :size="16" />
          </button>
        </div>

        <div v-if="!editingId" class="quick-templates">
          <span>模板：</span>
          <button type="button" class="btn btn-sm" @click="applyTemplate('OLLAMA')">Ollama</button>
          <button type="button" class="btn btn-sm" @click="applyTemplate('DEEPSEEK')">DeepSeek</button>
          <button type="button" class="btn btn-sm" @click="applyTemplate('QWEN')">通义千问</button>
        </div>

        <div class="modal-body">
          <div class="form-row-2">
            <label class="field">
              <span>名称 *</span>
              <input v-model="form.name" class="input" placeholder="如：本机 Ollama" />
            </label>
            <label class="field">
              <span>服务商</span>
              <select v-model="form.provider" class="select">
                <option value="OLLAMA">OLLAMA</option>
                <option value="DEEPSEEK">DEEPSEEK</option>
                <option value="QWEN">QWEN</option>
                <option value="OPENAI_COMPAT">OPENAI_COMPAT</option>
                <option v-if="form.provider === 'BUILTIN_RULE'" value="BUILTIN_RULE">BUILTIN_RULE</option>
              </select>
            </label>
          </div>

          <label class="field">
            <span>接口地址 *</span>
            <input v-model="form.baseUrl" class="input mono" placeholder="https://api.deepseek.com/v1" />
          </label>

          <div class="form-row-2">
            <label class="field">
              <span>Model ID *</span>
              <input v-model="form.modelName" class="input mono" placeholder="deepseek-chat" />
            </label>
            <label class="field">
              <span>API Key</span>
              <input v-model="form.apiKey" type="password" class="input mono" placeholder="留空保持不变" />
            </label>
          </div>

          <div class="form-row-2">
            <label class="field">
              <span>Temperature</span>
              <input v-model.number="form.temperature" type="number" step="0.1" min="0" max="1" class="input" />
            </label>
            <label class="field">
              <span>Max Tokens</span>
              <input v-model.number="form.maxTokens" type="number" step="256" class="input" />
            </label>
          </div>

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
import { onMounted, reactive, ref } from 'vue'
import { Brain, Check, Cloud, Cpu, Lock, Pencil, Plus, RefreshCw, Sparkles, Trash2, X, Zap } from 'lucide-vue-next'
import { api } from '../api/client'
import type { LlmModel } from '../types'

const emit = defineEmits<{ (e: 'updated'): void }>()

const models = ref<LlmModel[]>([])
const testingId = ref<number | null>(null)
const testStatus = ref<Record<number, { ok: boolean; latencyMs: number; message: string }>>({})
const syncingOllama = ref(false)
const syncMessage = ref('')
const syncOk = ref(true)

async function handleSyncOllama() {
  syncingOllama.value = true
  syncMessage.value = ''
  try {
    const res = await api.syncOllamaModels(false)
    syncOk.value = true
    syncMessage.value = res.message
    await loadModels()
    emit('updated')
  } catch (e: any) {
    syncOk.value = false
    syncMessage.value = e?.message || '无法连接本机 Ollama（请确认 ollama serve 已启动）'
  } finally {
    syncingOllama.value = false
  }
}

const modalOpen = ref(false)
const editingId = ref<number | null>(null)
const saving = ref(false)
const formError = ref('')

const form = reactive<LlmModel>({
  name: '',
  provider: 'OPENAI_COMPAT',
  baseUrl: '',
  apiKey: '',
  modelName: '',
  temperature: 0.2,
  maxTokens: 2048,
  enabled: true,
  isDefault: false,
  description: ''
})

function providerIcon(p: string) {
  if (p === 'BUILTIN_RULE') return Sparkles
  if (p === 'OLLAMA') return Lock
  if (p === 'DEEPSEEK') return Brain
  if (p === 'QWEN') return Cloud
  return Cpu
}

function providerIconStyle(p: string) {
  const map: Record<string, string> = {
    BUILTIN_RULE: '#19c2a0',
    OLLAMA: '#10b981',
    DEEPSEEK: '#3b82f6',
    QWEN: '#a855f7',
    OPENAI_COMPAT: '#f59e0b'
  }
  const c = map[p] || '#3b82f6'
  return { background: c + '22', color: c }
}

function keyStatusLabel(m: LlmModel) {
  if (m.provider === 'BUILTIN_RULE' || m.provider === 'OLLAMA') return '免 Key'
  return m.apiKey ? '已配置' : '未配置'
}

function keyBadgeClass(m: LlmModel) {
  if (m.provider === 'BUILTIN_RULE' || m.provider === 'OLLAMA') return 'badge-neutral'
  return m.apiKey ? 'badge-healthy' : 'badge-critical'
}

async function loadModels() {
  models.value = await api.listModels()
}

async function handleSetDefault(m: LlmModel) {
  if (!m.id) return
  await api.setDefaultModel(m.id)
  await loadModels()
  emit('updated')
}

async function handleTest(m: LlmModel) {
  if (!m.id) return
  testingId.value = m.id
  try {
    testStatus.value[m.id] = await api.testModel(m.id)
  } finally {
    testingId.value = null
  }
}

function openCreateModal() {
  editingId.value = null
  formError.value = ''
  applyTemplate('OLLAMA')
  modalOpen.value = true
}

function openEditModal(m: LlmModel) {
  editingId.value = m.id ?? null
  formError.value = ''
  Object.assign(form, { ...m })
  modalOpen.value = true
}

function applyTemplate(type: 'OLLAMA' | 'DEEPSEEK' | 'QWEN') {
  if (type === 'OLLAMA') {
    Object.assign(form, {
      name: '本机 Ollama',
      provider: 'OLLAMA',
      baseUrl: 'http://127.0.0.1:11434/v1',
      apiKey: 'ollama',
      modelName: 'qwen2.5:7b',
      description: ''
    })
  } else if (type === 'DEEPSEEK') {
    Object.assign(form, {
      name: 'DeepSeek Chat',
      provider: 'DEEPSEEK',
      baseUrl: 'https://api.deepseek.com/v1',
      apiKey: '',
      modelName: 'deepseek-chat',
      description: ''
    })
  } else {
    Object.assign(form, {
      name: '通义千问',
      provider: 'QWEN',
      baseUrl: 'https://dashscope.aliyuncs.com/compatible-mode/v1',
      apiKey: '',
      modelName: 'qwen-plus',
      description: ''
    })
  }
}

async function handleSave() {
  formError.value = ''
  if (!form.name.trim() || !form.modelName.trim()) {
    formError.value = '请填写名称和 Model ID'
    return
  }
  saving.value = true
  try {
    if (editingId.value) {
      await api.updateModel(editingId.value, { ...form })
    } else {
      await api.createModel({ ...form })
    }
    modalOpen.value = false
    await loadModels()
    emit('updated')
  } catch (e: any) {
    formError.value = e?.message || '保存失败'
  } finally {
    saving.value = false
  }
}

async function handleDelete(m: LlmModel) {
  if (!m.id || !confirm(`确认删除「${m.name}」吗？删除后无法恢复。`)) return
  await api.deleteModel(m.id)
  await loadModels()
  emit('updated')
}

onMounted(() => {
  loadModels()
})
</script>

<style scoped>
.models-page {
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

.tb-left {
  display: flex;
  align-items: center;
  gap: 10px;
  flex-wrap: wrap;
}

.tb-actions {
  display: flex;
  align-items: center;
  gap: 8px;
}

.sync-msg {
  font-size: 12px;
  padding: 2px 9px;
  border-radius: 999px;
}

.sync-msg.is-ok {
  color: var(--healthy);
  background: var(--healthy-bg);
}

.sync-msg.is-err {
  color: var(--critical);
  background: var(--critical-bg);
}

.spin { animation: spin 0.9s linear infinite; }
@keyframes spin { to { transform: rotate(360deg); } }

.toolbar-title {
  margin: 0;
  font-size: 15px;
  font-weight: 700;
}

.models-grid {
  display: grid;
  grid-template-columns: repeat(auto-fill, minmax(248px, 1fr));
  gap: 12px;
}

.model-card {
  padding: 15px 16px;
  display: flex;
  flex-direction: column;
  gap: 10px;
  transition: border-color 0.15s ease, transform 0.15s ease;
}

.model-card:hover {
  border-color: var(--border-strong);
  transform: translateY(-2px);
}

.model-card.is-default {
  border-color: var(--accent2);
}

.model-head {
  display: flex;
  align-items: center;
  gap: 10px;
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

.model-title-block {
  flex: 1;
  min-width: 0;
}

.model-desc {
  margin: 0;
  font-size: 12px;
  color: var(--text-secondary);
  line-height: 1.5;
  display: -webkit-box;
  -webkit-line-clamp: 2;
  -webkit-box-orient: vertical;
  overflow: hidden;
}

.model-tags {
  display: flex;
  flex-wrap: wrap;
  gap: 6px;
  align-items: center;
}

.model-foot {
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
  gap: 4px;
  border: none;
  background: transparent;
  color: var(--accent2);
  font-size: 12px;
  font-weight: 600;
  cursor: pointer;
  padding: 0;
}

.use-link:hover {
  text-decoration: underline;
}

.default-hint {
  font-size: 11.5px;
  color: var(--healthy);
  font-weight: 600;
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

.name-row {
  display: flex;
  align-items: center;
  gap: 7px;
  flex-wrap: wrap;
}

.model-name {
  margin: 0;
  font-size: 14.5px;
  font-weight: 700;
}

.model-meta {
  font-size: 11.5px;
  color: var(--sub2);
  margin-top: 3px;
}

.meta-rows {
  display: flex;
  flex-direction: column;
  gap: 8px;
  padding: 10px 12px;
  border-radius: 8px;
  background: var(--panel2);
  border: 1px solid var(--border);
}

.meta-item {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 10px;
  font-size: 12px;
}

.meta-label {
  color: var(--sub2);
  flex-shrink: 0;
}

.meta-val {
  color: var(--text);
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.key-badge {
  padding: 1px 7px;
  font-size: 11px;
}

.param-bars {
  display: grid;
  grid-template-columns: 1fr 1fr;
  gap: 10px;
  padding-top: 4px;
}

.pb-head {
  display: flex;
  justify-content: space-between;
  font-size: 11px;
  color: var(--sub);
  margin-bottom: 4px;
}

.pb-track {
  height: 5px;
  border-radius: 999px;
  background: var(--border);
  overflow: hidden;
}

.pb-fill { height: 100%; border-radius: 999px; }
.pb-blue { background: var(--accent); }
.pb-emerald { background: var(--healthy); }

.test-banner {
  display: flex;
  align-items: center;
  gap: 7px;
  flex-wrap: wrap;
  padding: 8px 10px;
  border-radius: 8px;
  font-size: 12px;
  border: 1px solid;
}

.test-banner.is-ok {
  background: var(--healthy-bg);
  border-color: var(--healthy-border);
  color: var(--text);
}

.test-banner.is-err {
  background: var(--critical-bg);
  border-color: var(--critical-border);
  color: var(--text);
}

.test-badge {
  padding: 1px 6px;
  font-size: 10.5px;
}

.test-msg {
  color: var(--sub);
}

.model-actions {
  display: flex;
  gap: 7px;
  flex-wrap: wrap;
  margin-top: auto;
  padding-top: 2px;
}

.quick-templates {
  display: flex;
  align-items: center;
  gap: 7px;
  font-size: 12px;
  color: var(--sub2);
}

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
  max-width: 520px;
  padding: 18px 20px;
  display: flex;
  flex-direction: column;
  gap: 14px;
}

.modal-head { display: flex; justify-content: space-between; align-items: center; }
.modal-head h3 { margin: 0; font-size: 15.5px; }
.modal-body { display: flex; flex-direction: column; gap: 11px; }
.form-row-2 { display: grid; grid-template-columns: 1fr 1fr; gap: 10px; }
.field { display: flex; flex-direction: column; gap: 5px; font-size: 12px; font-weight: 600; color: var(--sub); }
.error-text { margin: 0; font-size: 12px; color: var(--critical); }
.modal-foot { display: flex; justify-content: flex-end; gap: 8px; }
</style>
