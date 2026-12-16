import { createRouter, createWebHistory } from 'vue-router'

const OverviewGrid = () => import('../views/OverviewGrid.vue')
const VideoDetail = () => import('../views/VideoDetail.vue')
const SeriesDetail = () => import('../views/SeriesDetail.vue')
const SettingsView = () => import('../views/SettingsView.vue')

const routes = [
  { path: '/', name: 'home', component: OverviewGrid },
  { path: '/video/:id', name: 'video', component: VideoDetail },
  { path: '/series/:id', name: 'series', component: SeriesDetail },
  { path: '/settings', name: 'settings', component: SettingsView },
]

export const router = createRouter({
  history: createWebHistory(),
  routes,
})
