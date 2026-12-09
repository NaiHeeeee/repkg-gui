<template>
    <div class="space-y-2 whitespace-pre-line wrap-anywhere leading-relaxed">
        <template v-for="(block, index) in blocks" :key="index">
            <component v-if="block.kind === 'heading'" :is="block.level === 2 ? 'h4' : block.level === 3 ? 'h5' : 'h6'"
                class="mt-3 mb-1 font-semibold" :class="block.level === 2 ? 'text-base' : block.level === 4 ? 'text-[var(--text-secondary)]' : ''">
                <ReleaseNotesInline :content="block.content" />
            </component>
            <p v-else-if="block.kind === 'paragraph'"><ReleaseNotesInline :content="block.content" /></p>
            <ul v-else-if="block.kind === 'list'" class="list-disc space-y-1 ps-5">
                <li v-for="(item, itemIndex) in block.items" :key="itemIndex">
                    <ReleaseNotesInline :content="item.content" />
                    <ul v-if="item.children.length" class="mt-1 list-[circle] space-y-1 ps-5">
                        <li v-for="(child, childIndex) in item.children" :key="childIndex">
                            <ReleaseNotesInline :content="child" />
                        </li>
                    </ul>
                </li>
            </ul>
            <hr v-else class="my-3 border-[var(--border-color)]">
        </template>
    </div>
</template>

<script setup lang="ts">
import { computed } from 'vue';
import { parseReleaseNotesMarkdown } from '../lib/release-notes-markdown';
import ReleaseNotesInline from './ReleaseNotesInline.vue';

const props = defineProps<{ markdown: string }>();
const blocks = computed(() => parseReleaseNotesMarkdown(props.markdown));
</script>
