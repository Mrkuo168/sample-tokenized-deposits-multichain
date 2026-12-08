<script setup lang="ts">
withDefaults(defineProps<{ disabled?: boolean; variant?: 'primary' | 'secondary' | 'danger' }>(), {
  variant: 'primary',
});
defineEmits<{ click: [] }>();
</script>

<template>
  <button
    type="button"
    :disabled="disabled"
    class="px-4 py-2 rounded font-medium transition-colors disabled:opacity-50"
    :class="{
      'bg-blue-600 text-white hover:bg-blue-700': variant === 'primary',
      'bg-red-600 text-white hover:bg-red-700': variant === 'danger',
      'bg-gray-200 text-gray-700 hover:bg-gray-300': variant === 'secondary',
    }"
    @click="$emit('click')"
  >
    <slot />
  </button>
</template>
