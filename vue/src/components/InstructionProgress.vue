<script setup lang="ts">
import { computed } from 'vue';
import { RouterLink } from 'vue-router';
import { useInstruction } from '../lib/queries';
import UiCard from './UiCard.vue';
import StatusSteps from './StatusSteps.vue';

const props = defineProps<{
  kind: 'mint' | 'redeem';
  instructionId: string;
  signer: string;
  amount: string;
  chainLabel: string;
  mxnAmount?: string;
}>();

const { data: detail } = useInstruction(() => props.instructionId);
const status = computed(() => detail.value?.status || 'FUNDED');
const steps = computed(() => (props.kind === 'mint' ? ['FUNDED', 'SUBMITTED', 'MINTED'] : ['FUNDED', 'SUBMITTED', 'BURNED']));
</script>

<template>
  <UiCard :title="kind === 'mint' ? 'Settlement Progress' : 'Redemption Progress'">
    <div class="space-y-4 text-sm">
      <StatusSteps :steps="steps" :current="status" />

      <div
        v-if="detail?.collateral"
        class="p-3 rounded border"
        :class="{
          'bg-blue-50 border-blue-200 text-blue-800': detail.collateral.status === 'LOCKED',
          'bg-green-50 border-green-200 text-green-800': detail.collateral.status === 'RELEASED',
          'bg-red-50 border-red-200 text-red-800': detail.collateral.status === 'FAILED',
        }"
      >
        <div class="flex items-center justify-between">
          <span class="font-medium">
            {{ detail.collateral.status === 'LOCKED' ? '🔒 CAD Collateral Locked' : '🔓 CAD Collateral Released' }}
          </span>
          <span class="font-mono text-xs">{{ detail.collateral.accountRef }}</span>
        </div>
      </div>

      <div v-if="status === 'FUNDED'" class="p-3 bg-yellow-50 border border-yellow-200 rounded text-yellow-800">
        Instruction signed. Waiting for the relayer to submit to {{ chainLabel }}...
      </div>
      <div v-else-if="status === 'SUBMITTED'" class="p-3 bg-blue-50 border border-blue-200 rounded text-blue-800">
        Submitted to {{ chainLabel }}. Waiting for ledger confirmation...
      </div>
      <div v-else-if="status === 'MINTED'" class="p-3 bg-green-50 border border-green-200 rounded text-green-800">
        <div class="font-medium">Complete — {{ amount }} tCAD minted</div>
        <div class="mt-1">The auto-transfer to MX follows automatically. Check History for the full trail.</div>
      </div>
      <div v-else-if="status === 'BURNED'" class="p-3 bg-green-50 border border-green-200 rounded text-green-800">
        <div class="font-medium">Burn confirmed on the ledger</div>
        <div v-if="mxnAmount" class="mt-1">
          MXN payout of <strong>{{ mxnAmount }} MXN</strong> posted (simulated — banking rail integration deferred).
        </div>
      </div>
      <div v-else-if="status === 'FAILED'" class="p-3 bg-red-50 border border-red-200 rounded text-red-800">
        Transaction failed{{ detail?.failureReason ? `: ${detail.failureReason}` : '' }}.
      </div>

      <div class="text-xs text-gray-500 space-y-1">
        <div><strong>Instruction ID:</strong> <code class="break-all">{{ instructionId }}</code></div>
        <div><strong>Signer:</strong> <code>{{ signer }}</code></div>
        <div v-if="detail?.txHash"><strong>Ledger ref:</strong> <code class="break-all">{{ detail.txHash }}</code></div>
      </div>
      <RouterLink to="/history" class="inline-block text-blue-600 hover:text-blue-800 text-sm font-medium">
        View full audit trail →
      </RouterLink>
    </div>
  </UiCard>
</template>
