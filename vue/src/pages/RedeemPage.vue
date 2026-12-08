<script setup lang="ts">
import { computed, ref, watch } from 'vue';
import UiCard from '../components/UiCard.vue';
import UiButton from '../components/UiButton.vue';
import UiInput from '../components/UiInput.vue';
import ChainSelect from '../components/ChainSelect.vue';
import InstructionProgress from '../components/InstructionProgress.vue';
import { api } from '../lib/api';
import { useBalance, useRedeem } from '../lib/queries';
import { settings } from '../lib/settings';
import { formatAmount, fxDisplay, parseUnits } from '../lib/format';
import type { Chain, MintResponse } from '../lib/types';

const chain = ref<Chain>('BESU');
const amount = ref('100');
const reference = ref('');
const fromParty = computed(() => (chain.value === 'CANTON' ? settings.mxParty : settings.mxWallet));
const result = ref<MintResponse | null>(null);
const converted = ref<{ mxnAmount: string; rate: number } | null>(null);
const inputError = ref('');
const redeem = useRedeem();
const { data: balance } = useBalance(chain, fromParty);

watch(chain, () => (result.value = null));

let seq = 0;
watch(
  amount,
  async (value) => {
    const mine = ++seq;
    let raw: string;
    try {
      raw = parseUnits(value);
    } catch {
      converted.value = null;
      return;
    }
    try {
      const res = await api.convertFx(raw);
      if (mine === seq) converted.value = res;
    } catch {
      if (mine === seq) converted.value = null;
    }
  },
  { immediate: true },
);

const mxnPreview = computed(() => (converted.value ? formatAmount(converted.value.mxnAmount) : undefined));

async function submit() {
  inputError.value = '';
  let raw: string;
  try {
    raw = parseUnits(amount.value);
  } catch (e) {
    inputError.value = (e as Error).message;
    return;
  }
  result.value = await redeem.mutateAsync({
    chain: chain.value,
    asset: chain.value === 'BESU' ? settings.tokenAddress : undefined,
    amount: raw,
    fromParty: fromParty.value,
    toParty: fromParty.value,
    reference: reference.value || undefined,
  });
}
</script>

<template>
  <div class="space-y-6 max-w-2xl">
    <h1 class="text-2xl font-bold text-gray-800">Redeem (Burn → MXN Payout)</h1>

    <UiCard>
      <div class="flex items-center gap-4 text-sm text-gray-600">
        <span class="flex items-center gap-2"><span class="w-3 h-3 rounded-full bg-orange-400"></span>tCAD burned on the ledger</span>
        <span class="text-gray-300">→</span>
        <span class="flex items-center gap-2"><span class="w-3 h-3 rounded-full bg-green-400"></span>MXN disbursed off-chain</span>
      </div>
    </UiCard>

    <UiCard title="Redeem Parameters">
      <div class="space-y-4">
        <ChainSelect v-model="chain" />
        <UiInput v-model="amount" label="Amount (tCAD to burn)" placeholder="100" />
        <UiInput :model-value="fromParty" label="Burn from (MX holding tCAD)" disabled />
        <div v-if="balance" class="text-sm text-gray-600"><strong>MX balance:</strong> {{ balance.balance }} tCAD</div>
        <UiInput v-model="reference" label="Reference (optional)" placeholder="REDEEM-REF-001" />

        <div v-if="converted" class="p-4 bg-green-50 border border-green-200 rounded">
          <div class="text-sm text-green-800"><strong>MX will receive:</strong></div>
          <div class="text-2xl font-bold text-green-700 mt-1">{{ mxnPreview }} MXN</div>
          <div class="text-xs text-green-600 mt-1">{{ amount }} tCAD × {{ fxDisplay(converted.rate) }}</div>
        </div>

        <UiButton :disabled="!amount || !fromParty || redeem.isPending.value" @click="submit">
          {{ redeem.isPending.value ? 'Signing...' : 'Redeem & Burn' }}
        </UiButton>
        <div v-if="inputError || redeem.isError.value" class="p-3 bg-red-50 text-red-700 rounded text-sm">
          {{ inputError || redeem.error.value?.message }}
        </div>
      </div>
    </UiCard>

    <InstructionProgress
      v-if="result"
      kind="redeem"
      :instruction-id="result.instructionId"
      :signer="result.signer"
      :amount="amount"
      :mxn-amount="result.mxnAmount ? formatAmount(result.mxnAmount) : mxnPreview"
      :chain-label="chain === 'CANTON' ? 'Canton' : 'Besu'"
    />
  </div>
</template>
