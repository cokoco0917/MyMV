<template>
  <div
    v-if="visible"
    class="fixed inset-0 z-[9999] bg-slate-950 text-slate-200 overflow-y-auto p-4 sm:p-6 font-mono"
  >
    <div class="max-w-7xl mx-auto space-y-6">
      <div class="flex flex-wrap items-center justify-between gap-4 border-b border-slate-800 pb-4">
        <div class="flex items-center gap-3">
          <div class="h-3 w-3 rounded-full bg-emerald-400 animate-pulse"></div>
          <h1 class="text-lg font-bold tracking-tight text-slate-100">
            Docker Host &amp; Container Telemetry — demo-host
          </h1>
        </div>
        <div class="flex items-center gap-4 text-xs text-slate-400">
          <span>Kernel: 6.6.0-generic</span>
          <span>Uptime: 42d 18h 11m</span>
          <button
            @click="$emit('close')"
            class="px-2.5 py-1 rounded bg-slate-900 border border-slate-800 hover:border-slate-700 text-slate-400 hover:text-slate-200 transition"
            title="Double-tap Esc to return"
          >
            Detached
          </button>
        </div>
      </div>

      <div class="grid grid-cols-2 md:grid-cols-4 gap-4">
        <div class="bg-slate-900/70 border border-slate-800 rounded-lg p-4">
          <div class="text-xs text-slate-400">CPU Load (1m / 5m / 15m)</div>
          <div class="text-2xl font-bold text-emerald-400 mt-1">14.2%</div>
          <div class="text-xs text-slate-500 mt-1">0.48 / 0.52 / 0.41</div>
        </div>
        <div class="bg-slate-900/70 border border-slate-800 rounded-lg p-4">
          <div class="text-xs text-slate-400">Memory Usage</div>
          <div class="text-2xl font-bold text-sky-400 mt-1">11.4 / 32.0 GB</div>
          <div class="text-xs text-slate-500 mt-1">35.6% committed</div>
        </div>
        <div class="bg-slate-900/70 border border-slate-800 rounded-lg p-4">
          <div class="text-xs text-slate-400">ZFS Pool (/data)</div>
          <div class="text-2xl font-bold text-indigo-400 mt-1">18.2 / 32.0 TB</div>
          <div class="text-xs text-slate-500 mt-1">ONLINE · 0 scrub errors</div>
        </div>
        <div class="bg-slate-900/70 border border-slate-800 rounded-lg p-4">
          <div class="text-xs text-slate-400">Network I/O (eth0)</div>
          <div class="text-2xl font-bold text-amber-400 mt-1">12.8 MB/s</div>
          <div class="text-xs text-slate-500 mt-1">RX 1.4 MB/s · TX 11.4 MB/s</div>
        </div>
      </div>

      <div class="bg-slate-900/70 border border-slate-800 rounded-lg overflow-hidden">
        <div class="px-4 py-3 border-b border-slate-800 flex items-center justify-between">
          <span class="text-sm font-semibold text-slate-200">Running Containers (6)</span>
          <span class="text-xs text-slate-500">Docker Engine 27.3.1</span>
        </div>
        <div class="overflow-x-auto">
          <table class="w-full text-left text-xs">
            <thead class="bg-slate-900 text-slate-400 border-b border-slate-800">
              <tr>
                <th class="px-4 py-2.5">CONTAINER ID</th>
                <th class="px-4 py-2.5">NAME</th>
                <th class="px-4 py-2.5">IMAGE</th>
                <th class="px-4 py-2.5">STATUS</th>
                <th class="px-4 py-2.5">CPU %</th>
                <th class="px-4 py-2.5">MEM USAGE</th>
              </tr>
            </thead>
            <tbody class="divide-y divide-slate-800/70">
              <tr v-for="c in containers" :key="c.id" class="hover:bg-slate-800/40">
                <td class="px-4 py-2.5 text-slate-400">{{ c.id }}</td>
                <td class="px-4 py-2.5 font-semibold text-slate-200">{{ c.name }}</td>
                <td class="px-4 py-2.5 text-slate-400">{{ c.image }}</td>
                <td class="px-4 py-2.5 text-emerald-400">{{ c.status }}</td>
                <td class="px-4 py-2.5">{{ c.cpu }}</td>
                <td class="px-4 py-2.5">{{ c.mem }}</td>
              </tr>
            </tbody>
          </table>
        </div>
      </div>
    </div>
  </div>
</template>

<script setup>
defineProps({
  visible: { type: Boolean, default: false },
})
defineEmits(['close'])

const containers = [
  { id: 'demo-node-01', name: 'edge-proxy', image: 'example/edge-proxy:latest', status: 'Up 42 days (healthy)', cpu: '0.42%', mem: '64.2 MiB' },
  { id: 'demo-node-02', name: 'app-database', image: 'example/database:latest', status: 'Up 42 days (healthy)', cpu: '1.85%', mem: '512.0 MiB' },
  { id: 'demo-node-03', name: 'app-cache', image: 'example/cache:latest', status: 'Up 42 days (healthy)', cpu: '0.18%', mem: '28.4 MiB' },
  { id: 'demo-node-04', name: 'admin-console', image: 'example/admin-console:latest', status: 'Up 18 days', cpu: '0.09%', mem: '41.8 MiB' },
  { id: 'demo-node-05', name: 'dns-updater', image: 'example/dns-updater:latest', status: 'Up 42 days', cpu: '0.02%', mem: '14.1 MiB' },
  { id: 'demo-node-06', name: 'metrics-agent', image: 'example/metrics-agent:latest', status: 'Up 42 days', cpu: '0.31%', mem: '22.6 MiB' },
]
</script>
