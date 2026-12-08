<script setup lang="ts">
import { ref } from 'vue';
import UiCard from '../components/UiCard.vue';
import UiInput from '../components/UiInput.vue';
import ChainSelect from '../components/ChainSelect.vue';
import { useBalance, useBlockNumber, useIsExecuted, useTokenInfo } from '../lib/queries';
import type { Chain } from '../lib/types';

const chain = ref<Chain>('BESU');
const instructionId = ref('');
const holder = ref('');
const { data: token } = useTokenInfo(chain);
const { data: height } = useBlockNumber(chain);
const { data: executed, isLoading: execLoading } = useIsExecuted(chain, instructionId);
const { data: balance } = useBalance(chain, holder);
</script>

<template>
  <div class="space-y-6 max-w-2xl">
    <div class="flex items-end justify-between gap-4">
      <h1 class="text-2xl font-bold text-gray-800">On-Ledger State</h1>
      <div class="w-64"><ChainSelect v-model="chain" /></div>
    </div>

    <div class="grid grid-cols-2 gap-4">
      <UiCard>
        <div class="text-2xl font-bold text-blue-600">{{ height?.toLocaleString() ?? '---' }}</div>
        <div class="text-gray-500 text-sm">{{ chain === 'BESU' ? 'Current block' : 'Ledger-end offset' }}</div>
      </UiCard>
      <UiCard>
        <div class="text-2xl font-bold text-green-600">{{ chain === 'BESU' ? '70924' : 'Canton' }}</div>
        <div class="text-gray-500 text-sm">{{ chain === 'BESU' ? 'Chain ID' : 'Network' }}</div>
      </UiCard>
    </div>

    <UiCard v-if="token" title="Token Info (via the platform API)">
      <div class="grid grid-cols-2 gap-4 text-sm">
        <div><strong>Name:</strong> {{ token.name }}</div>
        <div><strong>Symbol:</strong> {{ token.symbol }}</div>
        <div><strong>Total Supply:</strong> {{ Number.parseFloat(token.totalSupply).toLocaleString() }}</div>
        <div><strong>Decimals:</strong> {{ token.decimals }}</div>
      </div>
    </UiCard>

    <UiCard title="Check Execution Status">
      <div class="space-y-3">
        <UiInput v-model="instructionId" label="Instruction ID (bytes32)" placeholder="0x..." />
        <div v-if="instructionId.startsWith('0x')" class="p-3 bg-gray-50 rounded">
          <span v-if="execLoading" class="text-gray-500">Querying the ledger...</span>
          <span v-else-if="executed === true" class="text-green-700 font-medium">Executed on the ledger</span>
          <span v-else-if="executed === false" class="text-yellow-700 font-medium">Not yet executed</span>
        </div>
      </div>
    </UiCard>

    <UiCard title="Check Balance">
      <div class="space-y-3">
        <UiInput v-model="holder" :label="chain === 'BESU' ? 'Wallet address' : 'Canton party id'" placeholder="0x... / Party::1220..." />
        <div v-if="holder && balance" class="p-3 bg-gray-50 rounded">
          <span class="text-lg font-bold">{{ balance.balance }}</span>
          <span class="text-gray-500 ml-2">{{ token?.symbol || 'tCAD' }}</span>
        </div>
      </div>
    </UiCard>

    <UiCard title="How it works">
      <p class="text-sm text-gray-600">
        All ledger reads go through the platform API, which holds the only connection to the Besu RPC or the Canton
        participant. The browser never connects to a ledger node directly.
      </p>
    </UiCard>
  </div>
</template>
