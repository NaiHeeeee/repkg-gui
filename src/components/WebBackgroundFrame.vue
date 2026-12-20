<template>
  <iframe ref="frame" v-if="url" :src="url" title="Wallpaper" tabindex="-1" sandbox="allow-scripts" allow="autoplay"
    class="h-full w-full border-0 pointer-events-none" @load="loaded" @error="emit('error', $event)" />
</template>
<script setup lang="ts">
import { onMounted, onBeforeUnmount, ref, watch } from 'vue';
import { call, convertFileSrc } from '../lib/desktop';
const props = defineProps<{ path: string; soundEnabled?: boolean; volume?: number }>();
const emit = defineEmits<{ ready: []; error: [unknown] }>();
const token = crypto.randomUUID();
const url = ref('');
const frame = ref<HTMLIFrameElement>();
function updateSound() {
  frame.value?.contentWindow?.postMessage({ type: 'repkg-background-sound', enabled: props.soundEnabled === true, volume: props.volume ?? 1 }, '*');
}
function loaded() { updateSound(); emit('ready'); }
watch(() => [props.soundEnabled, props.volume], updateSound);
let stopped = false;
onMounted(async () => {
  try {
    const entry = await call('open_web_background', { path: props.path, token });
    if (stopped) {
      await call('close_web_background', { token });
      return;
    }
    // convertFileSrc encodes the path, but relative asset requests need actual slashes.
    const origin = new URL(convertFileSrc(token, 'web-background'));
    url.value = origin.protocol + '//' + origin.host + '/' + token + '/' + entry.split('/').map(encodeURIComponent).join('/');
  } catch (error) { if (!stopped) emit('error', error); }
});
onBeforeUnmount(() => {
  stopped = true;
  void call('close_web_background', { token }).catch(() => {});
});
</script>
