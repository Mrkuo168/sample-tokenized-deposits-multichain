<script setup lang="ts">
import { ref } from 'vue';
import UiCard from '../components/UiCard.vue';
import { useInstruction, useInstructions } from '../lib/queries';
import { formatAmount, formatTime, fxDisplay, shortenAddr } from '../lib/format';
import { INTENT_NAMES, STATUS_COLORS } from '../lib/types';

const STATUS_OPTIONS = ['', 'FUNDED', 'SUBMITTED', 'MINTED', 'TRANSFERRED', 'BURNED', 'FAILED'];
const statusFilter = ref('');
const selectedId = ref('');
const showChanges = ref(false);
const { data, isLoading } = useInstructions(statusFilter);
const { data: detail } = useInstruction(selectedId);
</script>

<template>
  <div class="space-y-6">
    <div class="flex items-center justify-between">
      <h1 class="text-2xl font-bold text-gray-800">Transaction History</h1>
      <select v-model="statusFilter" class="border rounded px-3 py-1.5 text-sm">
        <option v-for="s in STATUS_OPTIONS" :key="s" :value="s">{{ s || 'All Statuses' }}</option>
      </select>
    </div>

    <UiCard v-if="selectedId && detail" title="Instruction Detail">
      <div class="grid grid-cols-2 gap-4 text-sm">
        <div><strong>ID:</strong> <span class="font-mono text-xs break-all">{{ detail.instructionId }}</span></div>
        <div>
          <strong>Status:</strong>
          <span class="px-2 py-0.5 rounded text-xs font-medium" :class="STATUS_COLORS[detail.status]">{{ detail.status }}</span>
        </div>
        <div><strong>Ledger:</strong> {{ detail.chain }}</div>
        <div><strong>Intent:</strong> {{ INTENT_NAMES[detail.intent] }}</div>
        <div><strong>Entity:</strong> {{ detail.entity }}</div>
        <div><strong>Amount:</strong> {{ formatAmount(detail.amount) }} tCAD</div>
        <div><strong>From:</strong> <span class="font-mono text-xs break-all">{{ detail.cantonFromParty || detail.fromParty }}</span></div>
        <div><strong>To:</strong> <span class="font-mono text-xs break-all">{{ detail.cantonToParty || detail.toParty }}</span></div>
        <div><strong>Signer:</strong> <span class="font-mono text-xs">{{ detail.signer || '---' }}</span></div>
        <div><strong>Ledger ref:</strong> <span class="font-mono text-xs break-all">{{ detail.txHash || '---' }}</span></div>
        <div><strong>Reference:</strong> {{ detail.reference || '---' }}</div>
        <div><strong>Created:</strong> {{ formatTime(detail.createdTimestamp) }}</div>
        <div v-if="detail.failureReason" class="col-span-2 text-red-700"><strong>Failure:</strong> {{ detail.failureReason }}</div>
      </div>

      <div v-if="detail.collateral" class="mt-4">
        <h4 class="font-medium text-gray-700 mb-2">CAD Collateral (Off-Chain)</h4>
        <div
          class="p-3 rounded border"
          :class="detail.collateral.status === 'LOCKED' ? 'bg-blue-50 border-blue-200'
            : detail.collateral.status === 'RELEASED' ? 'bg-green-50 border-green-200' : 'bg-red-50 border-red-200'"
        >
          <div class="flex items-center justify-between text-sm">
            <span class="font-medium">{{ detail.collateral.status === 'LOCKED' ? '🔒 Locked' : '🔓 Released' }}</span>
            <span class="font-mono text-xs">{{ detail.collateral.accountRef }}</span>
          </div>
          <div class="mt-2 grid grid-cols-2 gap-2 text-xs text-gray-600">
            <div><strong>Amount:</strong> {{ formatAmount(detail.collateral.cadAmount) }} CAD</div>
            <div><strong>Locked at:</strong> {{ formatTime(detail.collateral.lockedAt) }}</div>
            <div v-if="detail.collateral.releasedAt"><strong>Released at:</strong> {{ formatTime(detail.collateral.releasedAt) }}</div>
          </div>
        </div>
      </div>

      <div v-if="detail.redemption" class="mt-4">
        <h4 class="font-medium text-gray-700 mb-2">MXN Disbursement (Off-Chain)</h4>
        <div
          class="p-3 rounded border"
          :class="detail.redemption.status === 'PENDING' ? 'bg-yellow-50 border-yellow-200'
            : detail.redemption.status === 'POSTED' ? 'bg-green-50 border-green-200' : 'bg-red-50 border-red-200'"
        >
          <div class="flex items-center justify-between text-sm">
            <span class="font-medium">
              {{ detail.redemption.status === 'PENDING' ? '⏳ Pending' : detail.redemption.status === 'POSTED' ? '✅ Posted' : '❌ Failed' }}
            </span>
            <span class="text-xs">{{ detail.redemption.fxSource }}</span>
          </div>
          <div class="mt-2 grid grid-cols-2 gap-2 text-xs text-gray-600">
            <div><strong>CAD burned:</strong> {{ formatAmount(detail.redemption.cadAmount) }} tCAD</div>
            <div><strong>MXN payout:</strong> {{ formatAmount(detail.redemption.mxnAmount) }} MXN</div>
            <div><strong>FX rate:</strong> {{ fxDisplay(detail.redemption.fxRate) }} CAD→MXN</div>
            <div><strong>Beneficiary:</strong> {{ detail.redemption.beneficiary }}</div>
            <div v-if="detail.redemption.postedAt"><strong>Posted at:</strong> {{ formatTime(detail.redemption.postedAt) }}</div>
          </div>
        </div>
      </div>

      <div v-if="detail.reconciliation" class="mt-4">
        <h4 class="font-medium text-gray-700 mb-2">Reconciliation</h4>
        <div
          class="p-3 rounded border"
          :class="detail.reconciliation.status === 'MATCHED' ? 'bg-emerald-50 border-emerald-200' : 'bg-red-50 border-red-200'"
        >
          <div class="flex items-center justify-between text-sm">
            <span class="font-medium">{{ detail.reconciliation.status === 'MATCHED' ? '✅ MATCHED' : '❌ MISMATCH' }}</span>
            <span class="text-xs text-gray-500">{{ formatTime(detail.reconciliation.reconciledAt) }}</span>
          </div>
          <div class="mt-2 grid grid-cols-3 gap-2 text-xs text-gray-600">
            <div><div class="text-gray-400 uppercase">Ledger burn</div><div class="font-medium">{{ formatAmount(detail.reconciliation.burnAmount) }} tCAD</div></div>
            <div><div class="text-gray-400 uppercase">CAD released</div><div class="font-medium">{{ formatAmount(detail.reconciliation.collateralReleased) }} CAD</div></div>
            <div><div class="text-gray-400 uppercase">MXN posted</div><div class="font-medium">{{ formatAmount(detail.reconciliation.mxnPosted) }} MXN</div></div>
          </div>
        </div>
      </div>

      <div v-if="detail.audit.length" class="mt-4">
        <div class="flex items-center justify-between mb-2">
          <h4 class="font-medium text-gray-700">Audit Trail</h4>
          <label class="text-xs text-gray-500 flex items-center gap-1">
            <input v-model="showChanges" type="checkbox" /> show before / after
          </label>
        </div>
        <div class="space-y-2">
          <div v-for="entry in detail.audit" :key="entry.id" class="text-xs">
            <div class="flex items-start gap-3">
              <span class="text-gray-400 whitespace-nowrap">{{ formatTime(entry.timestamp) }}</span>
              <span class="px-1.5 py-0.5 rounded font-medium" :class="STATUS_COLORS[entry.status] || 'bg-gray-100'">{{ entry.event }}</span>
              <span class="text-gray-500 whitespace-nowrap">{{ entry.actor }}</span>
              <span class="text-gray-600">{{ entry.detail }}</span>
            </div>
            <div v-if="showChanges && (entry.before || entry.after)" class="ml-24 mt-1 grid grid-cols-2 gap-2">
              <pre class="bg-gray-50 p-2 rounded overflow-x-auto">{{ entry.before || '—' }}</pre>
              <pre class="bg-gray-50 p-2 rounded overflow-x-auto">{{ entry.after || '—' }}</pre>
            </div>
          </div>
        </div>
      </div>
    </UiCard>

    <p v-if="isLoading" class="text-gray-500">Loading...</p>
    <UiCard v-else-if="!data?.instructions.length"><p class="text-gray-500">No instructions found.</p></UiCard>
    <div v-else class="bg-white rounded-lg shadow overflow-hidden">
      <table class="w-full text-sm">
        <thead class="bg-gray-50 border-b">
          <tr>
            <th class="text-left px-4 py-3 font-medium text-gray-600">ID</th>
            <th class="text-left px-4 py-3 font-medium text-gray-600">Status</th>
            <th class="text-left px-4 py-3 font-medium text-gray-600">Ledger</th>
            <th class="text-left px-4 py-3 font-medium text-gray-600">Type</th>
            <th class="text-left px-4 py-3 font-medium text-gray-600">Entity</th>
            <th class="text-right px-4 py-3 font-medium text-gray-600">Amount</th>
            <th class="text-left px-4 py-3 font-medium text-gray-600">From</th>
            <th class="text-left px-4 py-3 font-medium text-gray-600">To</th>
            <th class="text-left px-4 py-3 font-medium text-gray-600">Created</th>
          </tr>
        </thead>
        <tbody class="divide-y">
          <tr
            v-for="instr in data.instructions"
            :key="instr.instructionId"
            class="hover:bg-blue-50 cursor-pointer transition"
            :class="{ 'bg-blue-50': selectedId === instr.instructionId }"
            @click="selectedId = instr.instructionId"
          >
            <td class="px-4 py-3 font-mono text-xs">{{ instr.instructionId.slice(0, 10) }}...</td>
            <td class="px-4 py-3"><span class="px-2 py-0.5 rounded text-xs font-medium" :class="STATUS_COLORS[instr.status]">{{ instr.status }}</span></td>
            <td class="px-4 py-3 text-xs">{{ instr.chain }}</td>
            <td class="px-4 py-3 text-xs">{{ INTENT_NAMES[instr.intent] || `intent=${instr.intent}` }}</td>
            <td class="px-4 py-3">{{ instr.entity }}</td>
            <td class="px-4 py-3 text-right font-mono">{{ formatAmount(instr.amount) }}</td>
            <td class="px-4 py-3 font-mono text-xs">{{ shortenAddr(instr.fromParty) }}</td>
            <td class="px-4 py-3 font-mono text-xs">{{ shortenAddr(instr.toParty) }}</td>
            <td class="px-4 py-3 text-xs text-gray-500">{{ formatTime(instr.createdTimestamp) }}</td>
          </tr>
        </tbody>
      </table>
      <div class="px-4 py-2 bg-gray-50 text-xs text-gray-500 border-t">
        {{ data.count }} instruction{{ data.count !== 1 ? 's' : '' }}
      </div>
    </div>
  </div>
</template>
