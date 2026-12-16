<template>
  <BossKeyOverlay :visible="bossMode" @close="bossMode = false" />

  <LockScreen
    v-if="authChecked && authRequired"
    :has-password="authInfo.has_password"
    :has-pin="authInfo.has_pin"
    @unlocked="onUnlocked"
  />

  <router-view v-else-if="authChecked" />
</template>

<script setup>
import { onBeforeUnmount, onMounted, ref } from 'vue'
import { api, getToken, setToken } from './api/client'
import BossKeyOverlay from './components/BossKeyOverlay.vue'
import LockScreen from './components/LockScreen.vue'

const authChecked = ref(false)
const authRequired = ref(false)
const authInfo = ref({ auth_enabled: false, has_password: false, has_pin: false })
const bossMode = ref(false)

let lastEscTime = 0
let mediaRenewal

function renewMedia() {
  if (getToken()) api.refreshMediaSession().catch(() => {})
}

async function checkAuth() {
  try {
    const res = await api.getAuthStatus()
    authInfo.value = res
    authRequired.value = res.auth_enabled && !res.authenticated
    if (res.auth_enabled && res.authenticated) await api.refreshMediaSession()
  } catch {
    authRequired.value = authInfo.value.auth_enabled
  } finally {
    authChecked.value = true
  }
}

function onUnlocked() {
  authRequired.value = false
}

function onUnauthorized() {
  setToken('')
  checkAuth()
}

function onGlobalKeyDown(e) {
  if (e.key === 'Escape') {
    const now = Date.now()
    if (now - lastEscTime <= 350) {
      lastEscTime = 0
      bossMode.value = !bossMode.value
      if (bossMode.value) {
        window.dispatchEvent(new CustomEvent('mv:bosskey'))
      }
    } else {
      lastEscTime = now
    }
  }
}

onMounted(() => {
  checkAuth()
  mediaRenewal = setInterval(renewMedia, 5 * 60 * 1000)
  window.addEventListener('pageshow', renewMedia)
  document.addEventListener('visibilitychange', renewMedia)
  window.addEventListener('keydown', onGlobalKeyDown)
  window.addEventListener('mv:unauthorized', onUnauthorized)
})

onBeforeUnmount(() => {
  clearInterval(mediaRenewal)
  window.removeEventListener('pageshow', renewMedia)
  document.removeEventListener('visibilitychange', renewMedia)
  window.removeEventListener('keydown', onGlobalKeyDown)
  window.removeEventListener('mv:unauthorized', onUnauthorized)
})
</script>
