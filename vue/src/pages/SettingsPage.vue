<script setup lang="ts">
import { reactive, ref } from 'vue';
import UiCard from '../components/UiCard.vue';
import UiButton from '../components/UiButton.vue';
import UiInput from '../components/UiInput.vue';
import { getCredential, saveSettings, setCredential, settings } from '../lib/settings';
import type { Settings } from '../lib/types';

const draft = reactive<Settings>({ ...settings });
const credential = ref(getCredential());
const saved = ref(false);

function save() {
  saveSettings({ ...draft });
  setCredential(credential.value);
  saved.value = true;
  setTimeout(() => (saved.value = false), 2000);
}

const endpoints = [
  'POST /mint', 'POST /redeem', 'GET  /instructions[?status=]', 'GET  /instructions/{id}',
  'GET  /fx/rate', 'POST /fx/rate', 'POST /fx/convert',
  'GET  /chain/token?chain=', 'GET  /chain/balance?chain=&address=', 'GET  /chain/executed?chain=&instructionId=',
  'GET  /chain/block?chain=', 'GET  /audit/verify',
];
</script>

<template>
  <div class="space-y-6 max-w-2xl">
    <h1 class="text-2xl font-bold text-gray-800">Settings</h1>

    <UiCard title="API">
      <div class="space-y-4">
        <UiInput v-model="draft.apiBaseUrl" label="API base URL" placeholder="/api" />
        <label class="block">
          <span class="block text-sm font-medium text-gray-700 mb-1">Authentication</span>
          <select v-model="draft.authMode" class="w-full px-3 py-2 border border-gray-300 rounded">
            <option value="bearer">OAuth 2.0 bearer token (production)</option>
            <option value="basic">user:password (local demo only)</option>
          </select>
        </label>
        <UiInput
          v-model="credential"
          type="password"
          :label="draft.authMode === 'bearer' ? 'Access token' : 'user:password'"
        />
        <p class="text-xs text-gray-400">The credential is kept for this browser tab only (sessionStorage).</p>
      </div>
    </UiCard>

    <UiCard title="Parties">
      <div class="space-y-4">
        <UiInput v-model="draft.tokenAddress" label="Besu token address" />
        <UiInput v-model="draft.caWallet" label="Besu CA wallet" />
        <UiInput v-model="draft.mxWallet" label="Besu MX wallet" />
        <UiInput v-model="draft.caParty" label="Canton CA party" placeholder="AbcCA::1220..." />
        <UiInput v-model="draft.mxParty" label="Canton MX party" placeholder="AbcMX::1220..." />
      </div>
    </UiCard>

    <div class="flex items-center gap-4">
      <UiButton @click="save">Save Settings</UiButton>
      <span v-if="saved" class="text-green-600 text-sm">Saved!</span>
    </div>

    <UiCard title="Endpoints">
      <div class="text-sm text-gray-600 font-mono space-y-1">
        <div v-for="e in endpoints" :key="e">{{ e }}</div>
      </div>
    </UiCard>
  </div>
</template>
