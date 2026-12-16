<template>
  <div class="space-y-2">
    <div class="flex flex-wrap items-center gap-2 text-xs">
      <span class="font-medium text-zinc-400">发布日期：</span>
      <span class="text-zinc-100">{{ display }}</span>
      <span
        v-if="!editing"
        class="px-1.5 py-0.5 rounded border text-[10px]"
        :class="badgeClass"
      >{{ badgeText }}</span>
      <button
        v-if="!editing"
        type="button"
        class="px-2 py-0.5 rounded bg-zinc-800 hover:bg-zinc-700 text-zinc-200"
        @click="begin"
      >编辑</button>
      <button
        v-if="!editing && locked"
        type="button"
        :disabled="busy"
        class="px-2 py-0.5 rounded bg-zinc-900 hover:bg-zinc-800 border border-zinc-700 text-zinc-300 disabled:opacity-50"
        title="解锁后 AI 批处理可以重新填写"
        @click="unlock"
      >解除锁定</button>
    </div>

    <form v-if="editing" class="flex flex-wrap items-center gap-2" @submit.prevent="save">
      <label class="flex items-center gap-1.5 text-xs text-zinc-400">
        日期
        <input
          v-model="draft"
          type="date"
          class="bg-zinc-950 border border-zinc-700 rounded px-2 py-1 text-zinc-100"
          :disabled="busy"
        />
      </label>
      <button
        type="button"
        :disabled="busy"
        class="px-2 py-1 rounded bg-zinc-800 hover:bg-zinc-700 text-xs text-zinc-200 disabled:opacity-50"
        @click="draft = ''"
      >设为未知</button>
      <button
        :disabled="busy"
        class="px-2.5 py-1 rounded bg-indigo-600 hover:bg-indigo-500 text-xs text-white disabled:opacity-50"
      >保存</button>
      <button
        type="button"
        :disabled="busy"
        class="px-2 py-1 rounded bg-zinc-900 hover:bg-zinc-800 border border-zinc-700 text-xs text-zinc-300 disabled:opacity-50"
        @click="cancel"
      >取消</button>
      <span v-if="message" role="alert" class="text-xs text-amber-400">{{ message }}</span>
    </form>
  </div>
</template>

<script setup>
import { computed, ref } from 'vue'
import { api } from '../api/client'

const props = defineProps({
  id: { type: Number, required: true },
  value: { type: String, default: null },
  source: { type: String, default: 'unverified' },
  locked: { type: Boolean, default: false },
})
const emit = defineEmits(['updated'])

const editing = ref(false)
const busy = ref(false)
const draft = ref('')
const message = ref('')

const display = computed(() => props.value || (props.source === 'unverified' ? '未知' : '未知（已核实无日期）'))
const badgeText = computed(() => {
  if (props.locked) return '人工锁定'
  if (props.source === 'ai') return 'AI 填写'
  if (props.source === 'manual') return '人工录入'
  return '未核实'
})
const badgeClass = computed(() => {
  if (props.locked) return 'border-emerald-500/40 text-emerald-300'
  if (props.source === 'ai') return 'border-sky-500/40 text-sky-300'
  return 'border-zinc-700 text-zinc-400'
})

function begin() {
  draft.value = props.value || ''
  message.value = ''
  editing.value = true
}

function cancel() {
  editing.value = false
  message.value = ''
}

async function save() {
  busy.value = true
  message.value = ''
  try {
    const result = await api.setReleaseDate(props.id, draft.value || null, props.value || null)
    emit('updated', {
      release_date: result.release_date,
      release_date_source: result.release_date_source,
      release_date_locked: result.release_date_locked,
    })
    editing.value = false
  } catch (err) {
    message.value = err.message
    // A 409 means someone (or the AI batch) changed the value first. Reload it
    // and keep the typed draft so the user can compare before saving again.
    try {
      const fresh = await api.getVideo(props.id)
      if (fresh.release_date !== props.value) {
        emit('updated', {
          release_date: fresh.release_date,
          release_date_source: fresh.release_date_source,
          release_date_locked: Boolean(fresh.release_date_locked),
        })
        message.value = `当前库中为 ${fresh.release_date || '未知'}，请核对后再保存。`
      }
    } catch {
      // The original error stays visible.
    }
  } finally {
    busy.value = false
  }
}

async function unlock() {
  busy.value = true
  message.value = ''
  try {
    const result = await api.setReleaseDate(props.id, props.value || null, props.value || null, {
      locked: false,
    })
    emit('updated', {
      release_date: result.release_date,
      release_date_source: result.release_date_source,
      release_date_locked: result.release_date_locked,
    })
  } catch (err) {
    message.value = err.message
  } finally {
    busy.value = false
  }
}
</script>
