<script setup lang="ts">
import { ref } from 'vue';
import { useQueryClient } from '@tanstack/vue-query';
import UiCard from '../components/UiCard.vue';
import UiButton from '../components/UiButton.vue';
import UiInput from '../components/UiInput.vue';
import { api } from '../lib/api';
import { useFxRate } from '../lib/queries';
import { formatAmount, formatTime, fxDisplay, parseUnits } from '../lib/format';

const { data: fxRate, isLoading, refetch } = useFxRate();
const client = useQueryClient();
const testAmount = ref('1000');
const converted = ref<{ mxnAmount: string; rate: number } | null>(null);
const newRate = ref('');
const message = ref('');
const error = ref('');

async function convert() {
  error.value = '';
  try {
    converted.value = await api.convertFx(parseUnits(testAmount.value));
  } catch (e) {
    converted.value = null;
    error.value = (e as Error).message;
  }
}

async function setRate() {
  error.value = '';
  message.value = '';
  const scaled = Math.round(Number.parseFloat(newRate.value) * 1000);
  if (!Number.isFinite(scaled) || scaled <= 0) {
    error.value = 'Enter a positive rate, e.g. 14.045';
    return;
  }
  try {
    const res = await api.setFxRate(scaled, 'manual');
    message.value = `Rate set to ${res.display}`;
    await client.invalidateQueries({ queryKey: ['fxRate'] });
  } catch (e) {
    error.value = (e as Error).message;
  }
}
</script>

<template>
  <div class="space-y-6 max-w-2xl">
    <h1 class="text-2xl font-bold text-gray-800">FX Rate</h1>

    <UiCard>
      <p class="text-sm text-gray-600">
        The CAD→MXN rate comes from the <strong>Bank of Canada Valet API</strong> (series FXCADMXN), cached for one
        hour, or from a manual rate set by an FX administrator. Every change is written to the audit trail.
      </p>
    </UiCard>

    <UiCard title="Current Rate">
      <div v-if="isLoading" class="text-gray-500">Loading...</div>
      <div v-else-if="fxRate" class="space-y-3">
        <div class="text-3xl font-bold text-purple-600">{{ fxRate.display }}</div>
        <div class="text-sm text-gray-500">Source: {{ fxRate.setBy }} | Updated: {{ formatTime(fxRate.effectiveAt) }}</div>
        <UiButton variant="secondary" @click="refetch()">Refresh Rate</UiButton>
      </div>
      <div v-else class="text-yellow-600">No FX rate available yet.</div>
    </UiCard>

    <UiCard title="Set Manual Rate (FX administrator)">
      <div class="space-y-4">
        <UiInput v-model="newRate" label="CAD→MXN" placeholder="14.045" />
        <UiButton :disabled="!newRate" @click="setRate">Set Rate</UiButton>
        <div v-if="message" class="p-3 bg-green-50 text-green-700 rounded text-sm">{{ message }}</div>
      </div>
    </UiCard>

    <UiCard title="Conversion Calculator">
      <div class="space-y-4">
        <UiInput v-model="testAmount" label="CAD Amount" />
        <UiButton :disabled="!testAmount" @click="convert">Convert</UiButton>
        <div v-if="converted" class="p-3 bg-gray-50 rounded">
          <span class="text-lg font-bold">{{ testAmount }} CAD = {{ formatAmount(converted.mxnAmount) }} MXN</span>
          <span class="text-sm text-gray-500 ml-2">(rate: {{ fxDisplay(converted.rate) }})</span>
        </div>
      </div>
    </UiCard>
    <div v-if="error" class="p-3 bg-red-50 text-red-700 rounded text-sm">{{ error }}</div>
  </div>
</template>
