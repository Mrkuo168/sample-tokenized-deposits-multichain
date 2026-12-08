<script setup lang="ts">
defineProps<{ label: string; type?: string; placeholder?: string; disabled?: boolean }>();
const model = defineModel<string>({ default: '' });
</script>

<template>
  <label class="block">
    <span class="block text-sm font-medium text-gray-700 mb-1">{{ label }}</span>
    <input
      v-model="model"
      :type="type || 'text'"
      :placeholder="placeholder"
      :disabled="disabled"
      class="w-full px-3 py-2 border border-gray-300 rounded focus:ring-2 focus:ring-blue-500 focus:border-transparent disabled:bg-gray-50"
    />
  </label>
</template>
