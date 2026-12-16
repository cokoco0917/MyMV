<template>
  <div class="fixed inset-0 z-50 bg-zinc-950 flex items-center justify-center p-4">
    <div class="w-full max-w-sm bg-zinc-900 border border-zinc-800 rounded-2xl p-6 shadow-2xl space-y-5">
      <div class="text-center space-y-1">
        <div class="mx-auto w-12 h-12 rounded-xl bg-indigo-500/15 text-indigo-400 flex items-center justify-center mb-3">
          <Lock class="w-6 h-6" />
        </div>
        <h2 class="text-xl font-semibold text-zinc-100">MyMV 已锁定</h2>
        <p class="text-xs text-zinc-400">请输入访问密码或 PIN 码解锁</p>
      </div>

      <form @submit.prevent="submit" class="space-y-4">
        <div v-if="hasPassword && hasPin" class="flex rounded-lg bg-zinc-950 p-1 text-xs">
          <button
            type="button"
            @click="mode = 'password'"
            :class="mode === 'password' ? 'bg-zinc-800 text-white' : 'text-zinc-400'"
            class="flex-1 py-1.5 rounded-md font-medium transition"
          >
            密码登录
          </button>
          <button
            type="button"
            @click="mode = 'pin'"
            :class="mode === 'pin' ? 'bg-zinc-800 text-white' : 'text-zinc-400'"
            class="flex-1 py-1.5 rounded-md font-medium transition"
          >
            PIN 码
          </button>
        </div>

        <div>
          <input
            v-if="mode === 'password'"
            v-model="secret"
            type="password"
            placeholder="输入访问密码"
            autofocus
            class="w-full px-3.5 py-2.5 rounded-xl bg-zinc-950 border border-zinc-800 focus:border-indigo-500 focus:outline-none text-sm text-zinc-100"
          />
          <input
            v-else
            v-model="secret"
            type="password"
            inputmode="numeric"
            placeholder="输入 PIN 码"
            autofocus
            class="w-full px-3.5 py-2.5 rounded-xl bg-zinc-950 border border-zinc-800 focus:border-indigo-500 focus:outline-none text-center tracking-[0.4em] text-lg text-zinc-100"
          />
        </div>

        <p v-if="errorMsg" class="text-xs text-rose-400 text-center">{{ errorMsg }}</p>

        <button
          type="submit"
          :disabled="loading || !secret"
          class="w-full py-2.5 rounded-xl bg-indigo-600 hover:bg-indigo-500 disabled:opacity-50 text-sm font-medium text-white transition"
        >
          {{ loading ? '验证中...' : '解锁进入' }}
        </button>
      </form>
    </div>
  </div>
</template>

<script setup>
import { ref, watch } from 'vue'
import { Lock } from 'lucide-vue-next'
import { api, setToken } from '../api/client'

const props = defineProps({
  hasPassword: Boolean,
  hasPin: Boolean,
})
const emit = defineEmits(['unlocked'])

const mode = ref(props.hasPassword ? 'password' : 'pin')
const secret = ref('')
const errorMsg = ref('')
const loading = ref(false)

watch(
  () => [props.hasPassword, props.hasPin],
  ([pw, pin]) => {
    if (!pw && pin) mode.value = 'pin'
    else mode.value = 'password'
  }
)

async function submit() {
  errorMsg.value = ''
  loading.value = true
  try {
    const payload = mode.value === 'password' ? { password: secret.value } : { pin: secret.value }
    const res = await api.login(payload)
    setToken(res.access_token)
    await api.refreshMediaSession()
    secret.value = ''
    emit('unlocked')
  } catch (err) {
    errorMsg.value = err.message || '验证失败'
  } finally {
    loading.value = false
  }
}
</script>
