<template>
    <template v-for="(token, index) in content" :key="index">
        <strong v-if="token.kind === 'bold'">{{ token.text }}</strong>
        <code v-else-if="token.kind === 'code'" class="rounded bg-[var(--bg-tertiary)] px-1 font-mono">{{ token.text }}</code>
        <a v-else-if="token.kind === 'link'" :href="token.url" target="_blank" rel="noopener noreferrer"
            class="text-[var(--accent-fg)] underline" @click="openLink($event, token.url)">{{ token.text }}</a>
        <span v-else>{{ token.text }}</span>
    </template>
</template>

<script setup lang="ts">
import { call, isDesktop } from '../lib/desktop';
import type { InlineNote } from '../lib/release-notes-markdown';

defineProps<{ content: InlineNote[] }>();

function openLink(event: MouseEvent, path: string) {
  if (!isDesktop()) return;
  event.preventDefault();
  void call('open_release_notes_link', { path }).catch(() => undefined);
}
</script>
