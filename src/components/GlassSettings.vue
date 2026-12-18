<template>
  <section class="settings-glass rounded-lg px-4 py-3.5" aria-labelledby="glass-label">
    <div class="flex min-h-7 items-center justify-between gap-4">
      <label id="glass-label" for="glass-effect-toggle" class="text-sm font-medium leading-5">{{ t('settings.glass_effect') }}</label>
      <label class="toggle-switch">
        <input id="glass-effect-toggle" type="checkbox" :checked="settings['glass-effect']" aria-controls="glass-controls"
          @change="saveSetting('glass-effect', ($event.target as HTMLInputElement).checked)">
        <span class="toggle-slider"></span>
      </label>
    </div>
    <div v-if="settings['glass-effect']" id="glass-controls" class="mt-3 space-y-3 border-t border-[var(--border-subtle)] pt-3">
      <div class="flex flex-wrap items-center justify-between gap-2">
        <span id="strength-label" class="text-sm">{{ t('glass.strength') }}</span>
        <div class="glass-effect grid grid-cols-3 gap-1 rounded-lg p-1" role="group" aria-labelledby="strength-label">
          <button v-for="strength in glassStrengths" :key="strength" type="button" class="theme-btn rounded-md"
            :aria-pressed="settings['glass-strength'] === strength" @click="saveSetting('glass-strength', strength)">
            {{ t(`glass.${strength}`) }}
          </button>
        </div>
      </div>
      <template v-if="isDesktop()">
        <div class="flex flex-wrap items-center justify-between gap-2">
          <span id="backdrop-label" class="text-sm">{{ t('glass.backdrop') }}</span>
          <div class="glass-effect grid grid-cols-4 gap-1 rounded-lg p-1" role="group" aria-labelledby="backdrop-label">
            <button v-for="mode in windowBackdrops" :key="mode" type="button" class="theme-btn rounded-md"
              :aria-pressed="settings['window-backdrop'] === mode" @click="saveSetting('window-backdrop', mode)">
              {{ t(`glass.${mode}`) }}
            </button>
          </div>
        </div>
        <p v-if="settings['window-backdrop'] !== 'none' && (unsupported || wallpaperVisible)" role="status"
          class="text-xs leading-relaxed text-[var(--text-secondary)]">{{ t(unsupported ? 'glass.unavailable' : 'glass.wallpaper') }}</p>
      </template>
    </div>
  </section>
</template>

<script setup lang="ts">
import { t } from '../i18n';
import { isDesktop } from '../lib/desktop';
import { glassStrengths, saveSetting, settings, windowBackdrops } from '../lib/settings';

defineProps<{ unsupported: boolean; wallpaperVisible: boolean }>();
</script>
