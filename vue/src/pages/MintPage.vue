<script setup lang="ts">
import { computed, ref, watch } from 'vue';
import UiCard from '../components/UiCard.vue';
import UiButton from '../components/UiButton.vue';
import UiInput from '../components/UiInput.vue';
import ChainSelect from '../components/ChainSelect.vue';
import InstructionProgress from '../components/InstructionProgress.vue';
import { useBalance, useMint } from '../lib/queries';
import { settings } from '../lib/settings';
import { parseUnits } from '../lib/format';
import type { Chain, MintResponse } from '../lib/types';

const chain = ref<Chain>('BESU');
const amount = ref('100');
const reference = ref('');
const toParty = computed(() => (chain.value === 'CANTON' ? settings.caParty : settings.caWallet));
const result = ref<MintResponse | null>(null);
const inputError = ref('');
const mint = useMint();
const { data: balance } = useBalance(chain, toParty);

watch(chain, () => (result.value = null));

const amountNumber = computed(() => Number.parseFloat(amount.value));

async function submit() {
  inputError.value = '';
  let raw: string;
  try {
    raw = parseUnits(amount.value);
  } catch (e) {
    inputError.value = (e as Error).message;
    return;
  }
  result.value = await mint.mutateAsync({
    chain: chain.value,
    asset: chain.value === 'BESU' ? settings.tokenAddress : undefined,
    amount: raw,
    toParty: toParty.value,
    reference: reference.value || undefined,
    entity: 'CA',
  });
}
</script>

<template>
  <div class="space-y-6 max-w-2xl">
    <h1 class="text-2xl font-bold text-gray-800">Issue Tokenized CAD</h1>

    <UiCard>
      <div class="flex items-center gap-3 text-sm text-gray-600 flex-wrap">
        <span class="flex items-center gap-2"><span class="w-3 h-3 rounded-full bg-blue-400"></span>CAD locked (off-chain)</span>
        <span class="text-gray-300">→</span>
        <span class="flex items-center gap-2"><span class="w-3 h-3 rounded-full bg-emerald-400"></span>tCAD minted to CA</span>
        <span class="text-gray-300">→</span>
        <span class="flex items-center gap-2"><span class="w-3 h-3 rounded-full bg-orange-400"></span>Auto-transferred to MX</span>
      </div>
      <p class="text-xs text-gray-400 mt-2">
        Once the mint confirms, the platform creates a transfer instruction that moves tCAD from CA to MX.
      </p>
    </UiCard>

    <UiCard title="Mint Parameters">
      <div class="space-y-4">
        <ChainSelect v-model="chain" />
        <UiInput v-model="amount" label="Amount (tCAD)" placeholder="100" />
        <div v-if="amountNumber > 0" class="p-4 bg-blue-50 border border-blue-200 rounded">
          <div class="text-sm text-blue-800"><strong>Collateral requirement:</strong></div>
          <div class="text-2xl font-bold text-blue-700 mt-1">{{ amountNumber.toLocaleString() }} CAD</div>
          <div class="text-xs text-blue-600 mt-1">Locked in the CA collateral account before mint authorization</div>
        </div>
        <UiInput :model-value="toParty" label="Issuer (CA — receives minted tCAD)" disabled />
        <UiInput v-model="reference" label="Reference (optional, core-banking funding ref)" placeholder="SWIFT-REF-001" />
        <div v-if="balance" class="text-sm text-gray-500">Current balance: {{ balance.balance }} tCAD</div>

        <UiButton :disabled="!amount || !toParty || mint.isPending.value" @click="submit">
          {{ mint.isPending.value ? 'Signing & Creating...' : 'Issue tCAD' }}
        </UiButton>
        <div v-if="!toParty" class="p-3 bg-yellow-50 text-yellow-800 rounded text-sm">
          Set the CA {{ chain === 'CANTON' ? 'party' : 'wallet' }} in Settings first.
        </div>
        <div v-if="inputError || mint.isError.value" class="p-3 bg-red-50 text-red-700 rounded text-sm">
          {{ inputError || mint.error.value?.message }}
        </div>
      </div>
    </UiCard>

    <InstructionProgress
      v-if="result"
      kind="mint"
      :instruction-id="result.instructionId"
      :signer="result.signer"
      :amount="amount"
      :chain-label="chain === 'CANTON' ? 'Canton' : 'Besu'"
    />
  </div>
</template>
