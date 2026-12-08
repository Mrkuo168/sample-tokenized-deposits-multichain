<script setup lang="ts">
import { RouterLink, RouterView } from 'vue-router';

const navItems = [
  { to: '/', label: 'Dashboard' },
  { to: '/mint', label: 'Issue' },
  { to: '/redeem', label: 'Redeem' },
  { to: '/history', label: 'History' },
  { to: '/fx', label: 'FX Rate' },
  { to: '/on-chain', label: 'On-Ledger' },
  { to: '/settings', label: 'Settings' },
];
</script>

<template>
  <div class="min-h-screen bg-gray-50">
    <nav class="bg-white shadow-sm border-b">
      <div class="max-w-7xl mx-auto px-4 flex items-center h-14 gap-6">
        <span class="font-bold text-lg text-gray-900">Bank ABC</span>
        <span class="text-xs text-gray-400 border-l pl-4">Tokenized Deposits Pilot</span>
        <div class="flex gap-1 ml-8">
          <RouterLink
            v-for="item in navItems"
            :key="item.to"
            :to="item.to"
            class="px-3 py-1.5 rounded text-sm font-medium transition-colors text-gray-600 hover:bg-gray-100"
            exact-active-class="!bg-blue-100 !text-blue-800"
          >{{ item.label }}</RouterLink>
        </div>
      </div>
    </nav>
    <main class="max-w-7xl mx-auto px-4 py-6">
      <RouterView />
    </main>
  </div>
</template>
