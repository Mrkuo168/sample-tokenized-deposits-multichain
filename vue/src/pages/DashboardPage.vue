<script setup lang="ts">
import { ref } from 'vue';
import { RouterLink } from 'vue-router';
import UiCard from '../components/UiCard.vue';
import ChainSelect from '../components/ChainSelect.vue';
import { useBalance, useFxRate, useInstructions, useTokenInfo } from '../lib/queries';
import { settings } from '../lib/settings';
import { shortenAddr } from '../lib/format';
import type { Chain } from '../lib/types';

const chain = ref<Chain>('BESU');
const { data: token, isLoading: tokenLoading } = useTokenInfo(chain);
const { data: fxRate } = useFxRate();
const { data: instructions } = useInstructions('');
const caHolder = () => (chain.value === 'CANTON' ? settings.caParty : settings.caWallet);
const mxHolder = () => (chain.value === 'CANTON' ? settings.mxParty : settings.mxWallet);
const { data: caBalance } = useBalance(chain, caHolder);
const { data: mxBalance } = useBalance(chain, mxHolder);

const fmt = (v?: string) => (v ? Number.parseFloat(v).toLocaleString() : '0');
const lifecycle = ['FUNDED', 'SUBMITTED', 'MINTED', 'TRANSFERRED', 'BURNED'];
</script>

<template>
  <div class="space-y-6">
    <div class="flex items-end justify-between gap-4">
      <h1 class="text-2xl font-bold text-gray-800">Tokenized Deposits Pilot — Dashboard</h1>
      <div class="w-64"><ChainSelect v-model="chain" /></div>
    </div>

    <div class="grid grid-cols-1 md:grid-cols-4 gap-4">
      <UiCard>
        <div class="text-3xl font-bold text-blue-600">{{ tokenLoading ? '...' : fmt(token?.totalSupply) }}</div>
        <div class="text-gray-500">{{ token?.symbol || 'tCAD' }} Total Supply</div>
      </UiCard>
      <UiCard>
        <div class="text-3xl font-bold text-green-600">{{ fxRate ? fxRate.display : '---' }}</div>
        <div class="text-gray-500">FX Rate (CAD to MXN)</div>
      </UiCard>
      <UiCard>
        <div class="text-3xl font-bold text-purple-600">{{ chain === 'BESU' ? '70924' : 'Canton' }}</div>
        <div class="text-gray-500">{{ chain === 'BESU' ? 'Chain ID (Besu IBFT)' : 'Global Synchronizer' }}</div>
      </UiCard>
      <UiCard>
        <div class="text-3xl font-bold text-amber-600">2</div>
        <div class="text-gray-500">Entities (CA / MX)</div>
      </UiCard>
    </div>

    <div class="grid grid-cols-1 md:grid-cols-2 gap-4">
      <UiCard title="CA Wallet (issuer)">
        <div class="text-2xl font-bold text-emerald-600">
          {{ fmt(caBalance?.balance) }} <span class="text-sm font-normal text-gray-500">tCAD</span>
        </div>
        <div class="text-xs text-gray-400 font-mono mt-1">{{ shortenAddr(caHolder()) || '---' }}</div>
      </UiCard>
      <UiCard title="MX Wallet (receiver)">
        <div class="text-2xl font-bold text-orange-600">
          {{ fmt(mxBalance?.balance) }} <span class="text-sm font-normal text-gray-500">tCAD</span>
        </div>
        <div class="text-xs text-gray-400 font-mono mt-1">{{ shortenAddr(mxHolder()) || '---' }}</div>
      </UiCard>
    </div>

    <UiCard title="Settlement Lifecycle">
      <div class="flex items-center gap-2 text-sm flex-wrap">
        <span v-for="(s, i) in lifecycle" :key="s" class="flex items-center gap-1">
          <span class="px-2 py-1 bg-gray-100 rounded font-mono text-xs">{{ s }}</span>
          <span v-if="i < lifecycle.length - 1" class="text-gray-400">→</span>
        </span>
      </div>
      <p class="mt-3 text-gray-500 text-sm">
        Each instruction progresses through this lifecycle. The relayer submits to the ledger, the watcher confirms
        execution, and the stage handler chains the next step in the same database transaction.
      </p>
    </UiCard>

    <div class="grid grid-cols-1 md:grid-cols-2 gap-4">
      <UiCard title="Quick Actions">
        <div class="space-y-2">
          <RouterLink to="/mint" class="block p-3 bg-emerald-50 rounded hover:bg-emerald-100 transition">
            <span class="font-medium text-emerald-800">Issue tCAD</span>
            <span class="text-emerald-600 text-sm block">Issue tokenized CAD (auto-transfers to MX)</span>
          </RouterLink>
          <RouterLink to="/redeem" class="block p-3 bg-orange-50 rounded hover:bg-orange-100 transition">
            <span class="font-medium text-orange-800">Redeem (Burn)</span>
            <span class="text-orange-600 text-sm block">Burn tokens from the MX wallet with FX</span>
          </RouterLink>
          <RouterLink to="/fx" class="block p-3 bg-purple-50 rounded hover:bg-purple-100 transition">
            <span class="font-medium text-purple-800">Manage FX Rate</span>
            <span class="text-purple-600 text-sm block">Set the CAD→MXN conversion rate</span>
          </RouterLink>
          <RouterLink to="/history" class="block p-3 bg-blue-50 rounded hover:bg-blue-100 transition">
            <span class="font-medium text-blue-800">Transaction History</span>
            <span class="text-blue-600 text-sm block">
              {{ instructions ? `${instructions.count} instructions` : 'View all settlements' }}
            </span>
          </RouterLink>
        </div>
      </UiCard>
      <UiCard title="Architecture">
        <ul class="text-sm text-gray-600 space-y-1">
          <li><strong>Ledgers:</strong> Hyperledger Besu IBFT and/or Canton Network</li>
          <li><strong>Backend:</strong> Java 21 / Spring Boot 4.2, containers on Kubernetes</li>
          <li><strong>CSI signing:</strong> secp256k1 EIP-712 keys in HSM / KMS</li>
          <li><strong>Relayer / watcher:</strong> lease-based workers, idempotent per instruction</li>
          <li><strong>FX:</strong> Bank of Canada (CAD→MXN) or manual rate</li>
          <li><strong>Audit:</strong> PostgreSQL, append-only, before/after + hash chain</li>
        </ul>
      </UiCard>
    </div>
  </div>
</template>
