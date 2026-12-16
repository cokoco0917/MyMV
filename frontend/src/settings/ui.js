import { ref, watch } from 'vue'

const KEY = 'mv_page_size'
const allowed = [20, 30, 40, 50]
const saved = Number(localStorage.getItem(KEY))

export const pageSize = ref(allowed.includes(saved) ? saved : 30)

watch(pageSize, (value) => {
  const normalized = allowed.includes(Number(value)) ? Number(value) : 30
  if (value !== normalized) pageSize.value = normalized
  else localStorage.setItem(KEY, String(normalized))
})
