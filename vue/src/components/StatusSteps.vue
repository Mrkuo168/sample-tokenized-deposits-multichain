<script setup lang="ts">
import { computed } from 'vue';
import { STATUS_COLORS } from '../lib/types';

const props = defineProps<{ steps: string[]; current: string }>();
const currentIdx = computed(() => props.steps.indexOf(props.current));
</script>

<template>
  <div class="flex items-center gap-1">
    <span v-for="(step, i) in steps" :key="step" class="flex items-center gap-1">
      <span
        class="px-2 py-1 rounded text-xs font-medium"
        :class="i <= currentIdx ? STATUS_COLORS[step] : 'bg-gray-100 text-gray-400'"
      >{{ step }}</span>
      <span v-if="i < steps.length - 1" :class="i < currentIdx ? 'text-green-500' : 'text-gray-300'">→</span>
    </span>
  </div>
</template>
