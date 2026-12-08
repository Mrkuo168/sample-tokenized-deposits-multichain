<script setup lang="ts">
import type { Chain } from '../lib/types';
const model = defineModel<Chain>({ default: 'BESU' });
</script>

<template>
  <label class="block">
    <span class="block text-sm font-medium text-gray-700 mb-1">Settlement ledger</span>
    <select v-model="model" class="w-full px-3 py-2 border border-gray-300 rounded">
      <option value="BESU">Hyperledger Besu</option>
      <option value="CANTON">Canton Network</option>
    </select>
  </label>
</template>
